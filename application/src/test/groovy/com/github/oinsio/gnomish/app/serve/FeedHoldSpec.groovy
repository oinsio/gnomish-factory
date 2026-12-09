package com.github.oinsio.gnomish.app.serve

import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.app.FeedProviderConditions
import com.github.oinsio.gnomish.app.condition.ConditionFixtures
import com.github.oinsio.gnomish.app.port.git.BaseRefGit
import com.github.oinsio.gnomish.app.port.tracker.ConditionTracker
import com.github.oinsio.gnomish.app.take.DaemonConditionKind
import com.github.oinsio.gnomish.domain.egress.EgressRefusal
import com.github.oinsio.gnomish.domain.egress.EgressRefusedException
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.fake.BudgetedVirtualSleeper
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.logtext.RepeatSuppressor
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import java.time.Duration
import spock.lang.Specification

/**
 * FR7, NFR-P1 of add-subscription-limit-gate, design D7, D11: the feed's one hold question for one
 * cycle composes the daemon's conditions with the provider conditions in force, lists the provider
 * conditions at most once per cycle and not at all while a daemon condition holds, and lists them
 * through the feed's outage retry — an outage is retried, a refusal opens its daemon condition.
 */
class FeedHoldSpec extends Specification {

    private static final Duration IDLE = Duration.ofSeconds(30)

    private final VirtualClock clock = new VirtualClock(ConditionFixtures.NOW)
    private final BudgetedVirtualSleeper sleeper = new BudgetedVirtualSleeper(clock)
    private final InMemoryTracker tracker = new InMemoryTracker()
    private final List<RuntimeException> failures = []
    private int listings = 0

    private final ConditionTracker counting = [
        listConditions: {
            ->
            listings++
            if (!failures.isEmpty()) {
                throw failures.remove(0)
            }
            tracker.listConditions()
        }
    ] as ConditionTracker

    private DaemonCondition precondition(DaemonConditionKind kind) {
        new DaemonCondition(ConditionSubject.precondition(kind, {
            Optional.empty()
        } as PreconditionRecheck), clock,
        new Random(0), IDLE, Duration.ofMinutes(10))
    }

    private final DaemonCondition remote = new DaemonCondition(
    ConditionSubject.remote(BaseRefGit.UNWIRED, Path.of('.')), clock, new Random(0), IDLE, Duration.ofMinutes(10))
    private final DaemonCondition egress = precondition(DaemonConditionKind.EGRESS)

    private FeedHold hold() {
        def retry = new FeedOutageRetry(sleeper, {
            IDLE
        }, new RepeatSuppressor(clock, Duration.ofDays(1)))
        new FeedHold(new DaemonConditions(remote, [egress]),
        FeedProviderConditions.over(counting, ConditionFixtures.law(), [claude: 'team-a'], clock), retry,
        DaemonConditionFixtures.holdLog())
    }

    def "D7: a cycle with no condition is not held, and its second ask lists nothing more (NFR-P1)"() {
        given:
        def hold = hold()

        expect:
        !hold.holds()
        !hold.holds()
        listings == 1
    }

    def "D7: a condition covering every model holds the cycle; one covering a family does not (#scope)"() {
        given:
        tracker.recordCondition(null, ConditionFixtures.record(scope: scope), ConditionFixtures.TEXT)

        expect:
        hold().holds() == held

        where:
        scope | held
        ModelScope.ALL | true
        new ModelScope(['opus']) | false
    }

    def "D19 of add-sandbox-base-image: a cycle a daemon condition holds lists no provider condition"() {
        given:
        remote.openOnFailure('origin unreachable')
        def logs = LogCaptureSupport.attach(DaemonCondition)

        expect:
        hold().holds()
        listings == 0

        cleanup:
        logs?.detach()
    }

    def "NFR-R3: a listing that fails is retried after a backoff, and the cycle is judged on the listing that answered"() {
        given:
        tracker.recordCondition(null, ConditionFixtures.record(), ConditionFixtures.TEXT)
        failures << new IllegalStateException('tracker is down')
        def logs = LogCaptureSupport.attach(FeedOutageRetry)

        expect:
        hold().holds()
        listings == 2
        sleeper.slept == [IDLE]
        logs.list*.formattedMessage.any {
            it.startsWith(OperatorEvent.FEED_TRACKER_OUTAGE_SUSPECTED.head())
        }

        cleanup:
        logs?.detach()
    }

    def "FR18 of migrate-verify-to-executor-contract: a listing the egress guard refuses opens EGRESS, which holds the cycle"() {
        given:
        failures << new EgressRefusedException(new EgressRefusal(EgressRefusal.Reason.NOT_ALLOWLISTED,
                'https://api.github.com', 'host resolves outside the grant', 'tracker.github.api-url'))
        def logs = LogCaptureSupport.attach(DaemonCondition)
        def hold = hold()

        expect: 'held at once, unretried'
        hold.holds()
        egress.isOpen()
        sleeper.slept.isEmpty()

        and: 'the next ask is answered by the open condition, with no second listing'
        hold.holds()
        listings == 1
        logs.list*.formattedMessage.any {
            it.startsWith(OperatorEvent.CONDITION_EGRESS_OPENED.head())
        }

        cleanup:
        logs?.detach()
    }
}
