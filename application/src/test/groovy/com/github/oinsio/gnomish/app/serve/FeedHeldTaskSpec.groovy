package com.github.oinsio.gnomish.app.serve

import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTrackerHarness
import com.github.oinsio.gnomish.app.FeedProviderConditions
import com.github.oinsio.gnomish.app.condition.ConditionFixtures
import com.github.oinsio.gnomish.app.condition.ProviderConditions
import com.github.oinsio.gnomish.app.port.run.ProviderHoldLine
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionTracker
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.app.take.FeedPolicy
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.fake.BudgetedVirtualSleeper
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import java.time.ZoneOffset
import spock.lang.Specification

/**
 * FR9, D7, D20 of add-subscription-limit-gate (requirement "A held task is skipped by the daemons
 * its condition holds"): the real feed automaton over one in-memory tracker, its provider conditions
 * judged as {@code ServeAssembly} builds them — a law that runs {@code claude}, the account {@code
 * team-a} unless a feature names another. A task the tracker reports held by a condition in force
 * for the daemon is skipped; held by any other condition, or by one no longer in force, it is an
 * ordinary returned task, claimed ahead of fresh work. The feed lists the conditions once per cycle,
 * the selection included.
 *
 * <p>The ledger has a slot for every claim a feature makes, so no cycle waits on a slot thread: a
 * mutant that stops a slot from releasing fails a feature instead of parking it.
 */
class FeedHeldTaskSpec extends Specification {

    private static final Duration IDLE = Duration.ofSeconds(30)
    private static final ConditionIdentity OPUS_LIMIT =
    new ConditionIdentity(new ConditionKey('claude', 'team-a'), new ModelScope(['opus']))

    private final VirtualClock clock = new VirtualClock(ConditionFixtures.NOW)
    private final InMemoryTracker tracker = new InMemoryTracker()
    private int listings = 0

    private final ConditionTracker counting = [
        listConditions: {
            ->
            listings++
            tracker.listConditions()
        }
    ] as ConditionTracker

    private FeedAutomaton feed(Map<String, String> accounts = [claude: 'team-a'], Random random = new FixedRandom()) {
        ProviderConditions conditions = FeedProviderConditions.over(counting, ConditionFixtures.law(), accounts, clock)
        new FeedAssembly(VirtualTimeEquipment.on(clock, new BudgetedVirtualSleeper(clock)),
                new IdleTiming(IDLE, Duration.ofMinutes(2), Duration.ofHours(1), random), 100, new ProviderHoldLine(ZoneOffset.UTC))
                .feedAutomaton(tracker, InstanceId.generate('gnome'), new SlotLedger(2, clock), { TaskRef ref -> } as SlotRunner,
                DirtyNotifier.NOOP, DaemonConditionFixtures.closedConditions(), conditions)
    }

    private TaskRef ready(String id) {
        def ref = new TaskRef(id)
        new InMemoryTrackerHarness(tracker).seed(ref, new TaskSnapshot(id, UntrustedText.tracker('t'), UntrustedText.tracker('b')),
                new TrackerTaskState.Ready(), AbortFacts.none())
        ref
    }

    private TaskRef held(String id, ConditionIdentity condition = OPUS_LIMIT) {
        def ref = ready(id)
        tracker.markHeld(ref, condition, 'held by a provider condition')
        ref
    }

    private def recordOpusLimit() {
        tracker.recordCondition(null, ConditionFixtures.record(scope: new ModelScope(['opus'])), ConditionFixtures.TEXT)
    }

    // Scenario: serve/factory-serve / A held task is not claimed again by the held account
    def "FR9: a task held by a family condition in force for the daemon is not claimed; the next eligible task is"() {
        given: 'the held task heads the queue'
        def heldTask = held('PROJ-1')
        def fresh = ready('PROJ-2')
        recordOpusLimit()
        def feed = feed()

        when:
        def first = feed.step()
        def second = feed.step()

        then: 'the fresh task is claimed, the held one is not, and each cycle listed the conditions once'
        first == FeedState.FILLING
        !(fresh in readyRefs())
        readyRefs() == [heldTask]
        second == FeedState.IDLE_BLOCKED
        listings == 2
    }

    // Scenario: serve/factory-serve / Another account's daemon takes the held task first
    def "FR9, D7: a daemon running claude under another account claims the held task ahead of fresh tasks, draw #draw"() {
        given: 'fresh tasks queue ahead of the held one'
        ready('PROJ-1')
        ready('PROJ-2')
        def heldTask = held('PROJ-3')
        recordOpusLimit()

        when:
        def state = feed([claude: 'team-b'], new ZoneDrawRandom(draw)).step()

        then: 'the one claim of the cycle took the held task; both fresh ones are still ready'
        state == FeedState.FILLING
        readyRefs() == [
            new TaskRef('PROJ-1'),
            new TaskRef('PROJ-2')
        ]
        !(heldTask in readyRefs())

        where: 'every draw the head zone of the whole queue could answer (D21)'
        draw << (0..<FeedPolicy.HEAD_ZONE_K)
    }

    // The attempt half of the scenario — the pickup after the hold resumes the attempt it had — is
    // the resume flow's, pinned by ProviderHoldResumeSpec ("the pickup after the hold starts attempt
    // 1 again"); this feature pins the order.
    // Scenario: serve/factory-serve / The interrupted task is first after the hold
    def "FR9: once the condition holding a task is closed, the task is claimed before any fresh one, draw #draw"() {
        given: 'the held task is skipped while the condition is in force: the first cycle claims one fresh task'
        ready('PROJ-1')
        ready('PROJ-2')
        def heldTask = held('PROJ-3')
        def condition = recordOpusLimit()
        def feed = feed([claude: 'team-a'], new ZoneDrawRandom(draw))
        assert feed.step() == FeedState.FILLING
        def stillFresh = readyRefs() - heldTask
        assert stillFresh.size() == 1 && heldTask in readyRefs()

        when: 'a human closes the condition task'
        tracker.closeCondition(condition)
        def state = feed.step()

        then: 'the held task is claimed; the fresh one is still ready'
        state == FeedState.FILLING
        readyRefs() == stillFresh

        where: 'every draw the head zone of the whole queue could answer (D21)'
        draw << (0..<FeedPolicy.HEAD_ZONE_K)
    }

    def "D20: a task held by the all-model limit is claimed while only a family limit of its key is in force"() {
        given:
        ready('PROJ-1')
        def heldTask = held('PROJ-2', new ConditionIdentity(new ConditionKey('claude', 'team-a'), ModelScope.ALL))
        recordOpusLimit()

        when:
        def state = feed().step()

        then:
        state == FeedState.FILLING
        readyRefs() == [new TaskRef('PROJ-1')]
        !(heldTask in readyRefs())
    }

    /** The tasks still ready, in queue order: a claim takes a task out of the listing synchronously. */
    private List<TaskRef> readyRefs() {
        tracker.listReady(1000)*.ref()
    }
}
