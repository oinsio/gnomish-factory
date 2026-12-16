package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.app.condition.ConditionFixtures
import com.github.oinsio.gnomish.app.condition.ProviderConditions
import com.github.oinsio.gnomish.app.condition.UnreadableConditionLog
import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.git.*
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ConditionReading
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef
import com.github.oinsio.gnomish.app.port.tracker.ConditionTask
import com.github.oinsio.gnomish.app.port.tracker.ConditionTracker
import com.github.oinsio.gnomish.app.port.tracker.ReadyTask
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.take.FeedSelection
import com.github.oinsio.gnomish.app.take.TakeExitCodeMapper
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import spock.lang.Specification
/**
 * FR10, NFR-C1 of add-tracker-port and FR3, FR4 of enforce-finish-terminality: bare mode's FEED
 * READ — the three tracker reads that happen before any claim is attempted, and their order. The
 * decline sweep sits between the ready read and the open-front read on purpose: a reopened finished
 * task observed in the feed is declined even on a run that then takes nothing at all, so the
 * factory's "finished is terminal" answer does not depend on which task the walk happens to pick.
 *
 * <p>Driven through ports only (design D13(c) of split-into-modules). Named for the feed read
 * rather than the class so it does not collide with the composition root's own {@code
 * TakeBareAutoSpec}, which drives the whole bare flow end to end.
 *
 * <p>Added by task 8.7 of split-into-modules.
 */
class TakeBareAutoFeedReadSpec extends Specification implements RunChainFakes {

    private Tracker tracker = Mock(Tracker)

    /** The provider conditions the run reads once; none is open unless a scenario records one. */
    private ProviderConditions conditions = FeedProviderConditions.none(new VirtualClock(NOW))

    private TakeBareAuto bareAuto() {
        def git = new TaskGit(Stub(TaskStoreGit), Stub(TaskBranchGit) {
            locate(_, _) >> new BranchLocation.NotFound()
            classifyShape(_, _) >> new BranchShape.Bare()
        }, Stub(TaskWorktreeGit), new ClaimEpochBook())
        new TakeBareAuto(slotWiring(Stub(RunAssembly) {
            timeEquipment() >> VirtualTimeEquipment.on(new VirtualClock(NOW))
        }, git, tracker),
        new FeedSelection(Duration.ofMinutes(1), Duration.ofHours(1), 10, new Random(1)), conditions)
    }

    private TakeResult run() {
        bareAuto().run(runOrder(), tracker, INSTANCE).result()
    }

    // FR10: the feed is read, the open front is counted, and the walk decides — an empty feed ends
    // as EmptyQueue without any claim being attempted.
    def "reads the feed and the open front, then reports an empty queue when there is nothing ready"() {
        when:
        def result = run()

        then:
        1 * tracker.listReady(_) >> []
        1 * tracker.listOpen() >> []
        0 * tracker.claim(_, _)
        result instanceof TakeResult.EmptyQueue
    }

    // FR3, FR4 of enforce-finish-terminality: a REOPENED finished task in the feed is declined as
    // part of reading the feed — before the walk runs and regardless of what the walk then does. A
    // decline that only happened for the task the walk picked would let a reopened task sit in the
    // queue indefinitely behind other work.
    def "declines every reopened finished task it observes, even on a run that takes nothing"() {
        given:
        def reopened = new ReadyTask(new TaskRef('github:o/r#7'), AbortFacts.none(), false, true, UntrustedText.tracker('title'))

        when:
        def result = run()

        then:
        1 * tracker.listReady(_) >> [reopened]
        1 * tracker.declineFinished(reopened.ref(), _)

        and: 'and the run still took nothing — a reopened finished task is never a claim candidate'
        0 * tracker.claim(_, _)
        tracker.listOpen() >> []
        result instanceof TakeResult.Skipped
    }

    // FR7, D7, D11 of add-subscription-limit-gate: a condition covering every model, in force for
    // this factory, holds bare take before it reads the queue — nothing is listed or claimed, the
    // result is the clean no-op (exit 0), and the INFO line names the condition.
    // Scenario: tracker/tracker-take / Bare take under an all-model condition is a clean no-op
    def "FR7: under an all-model condition in force bare take claims nothing and exits 0 naming the condition"() {
        given:
        def recorded = new InMemoryTracker()
        recorded.recordCondition(null, ConditionFixtures.record(scope: ModelScope.ALL), ConditionFixtures.TEXT)
        conditions = FeedProviderConditions.over(recorded, ConditionFixtures.law(), [claude: 'team-a'], new VirtualClock(ConditionFixtures.NOW))
        def capture = LogCaptureSupport.attach(BareTakeClaimWalk, Level.INFO)

        when:
        def bare = bareAuto().run(runOrder(), tracker, INSTANCE)
        def result = bare.result()

        then:
        0 * tracker.listReady(_)
        0 * tracker.claim(_, _)
        result instanceof TakeResult.EmptyQueue
        bare.claimed().isEmpty()
        TakeExitCodeMapper.exitCodeFor(result) == 0
        capture.list*.formattedMessage == [
            'bare take: nothing eligible: a provider condition covering every model is in force:'
            + " account 'team-a': executor 'claude' reported a provider hold (quota) until 2026-12-09 13:00:00 Z"
            + ' (2026-12-09 13:00:00 UTC) on every model (condition tasks condition-1)'
        ]

        cleanup:
        capture?.detach()
    }

    // NFR-S1 of add-subscription-limit-gate: an unreadable condition task holds nothing — the run
    // reads the queue — and the run names it in one WARN.
    // Scenario: lifecycle/provider-conditions / An unreadable record holds nothing
    def "NFR-S1: an unreadable condition task leaves bare take reading the queue and is named once"() {
        given:
        ConditionTracker unreadable = [listConditions: {
                ->
                [
                    new ConditionTask(new ConditionRef('9'), new ConditionReading.Unreadable(), false)
                ]
            }] as ConditionTracker
        conditions = FeedProviderConditions.over(unreadable, ConditionFixtures.law(), [claude: 'team-a'], new VirtualClock(NOW))
        def capture = LogCaptureSupport.attach(UnreadableConditionLog)

        when:
        def result = run()

        then:
        1 * tracker.listReady(_) >> []
        1 * tracker.listOpen() >> []
        result instanceof TakeResult.EmptyQueue
        capture.list*.level == [Level.WARN]
        capture.list[0].formattedMessage.startsWith(OperatorEvent.PROVIDER_CONDITION_UNREADABLE.head() + 'provider condition task 9 ')

        cleanup:
        capture?.detach()
    }

    // FR7 of add-subscription-limit-gate: a condition of another account holds nothing here.
    def "FR7: an all-model condition of another account leaves bare take reading the queue"() {
        given:
        def recorded = new InMemoryTracker()
        recorded.recordCondition(null, ConditionFixtures.record(scope: ModelScope.ALL), ConditionFixtures.TEXT)
        conditions = FeedProviderConditions.over(recorded, ConditionFixtures.law(), [claude: 'team-b'], new VirtualClock(ConditionFixtures.NOW))

        when:
        def result = run()

        then:
        1 * tracker.listReady(_) >> []
        1 * tracker.listOpen() >> []
        result instanceof TakeResult.EmptyQueue
    }
}
