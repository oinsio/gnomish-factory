package com.github.oinsio.gnomish.app.serve

import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTrackerHarness
import com.github.oinsio.gnomish.app.FeedProviderConditions
import com.github.oinsio.gnomish.app.condition.ConditionFixtures
import com.github.oinsio.gnomish.app.condition.ProviderConditions
import com.github.oinsio.gnomish.app.port.run.ProviderHoldLine
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ConditionTracker
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.fake.BudgetedVirtualSleeper
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import spock.lang.Specification
import spock.lang.Timeout

/**
 * FR7, NFR-P1 of add-subscription-limit-gate, design D7, D11 (requirement "The feed claims nothing
 * under an all-model provider condition"): the real feed automaton over one in-memory tracker, its
 * provider conditions judged against a law whose stage runs {@code claude} and the factory's account
 * {@code team-a} for it, as {@code ServeAssembly} builds them. A condition covering every model, in
 * force for the daemon, holds every claim and the feed waits its idle interval; a condition of another
 * account, a family condition, a condition whose time has come and a closed one hold nothing; the
 * conditions are listed once per cycle.
 */
class FeedProviderHoldSpec extends Specification {

    private static final Duration IDLE = Duration.ofSeconds(30)
    private static final int WIP_LIMIT = 100
    private static final ProviderHoldLine HOLD_LINE = new ProviderHoldLine(ZoneOffset.UTC)

    private final VirtualClock clock = new VirtualClock(ConditionFixtures.NOW)
    private final InMemoryTracker tracker = new InMemoryTracker()
    private final List<TaskRef> launched = new CopyOnWriteArrayList<>()
    private int listings = 0

    /** The tracker the feed lists its conditions from: the served one, with each listing counted. */
    private final ConditionTracker counting = [
        listConditions: {
            ->
            listings++
            tracker.listConditions()
        }
    ] as ConditionTracker

    private FeedAutomaton feed(Map<String, String> accounts = [claude: 'team-a'], InstanceId instance = InstanceId.generate('gnome')) {
        ProviderConditions conditions = FeedProviderConditions.over(counting, ConditionFixtures.law(), accounts, clock)
        new FeedAssembly(VirtualTimeEquipment.on(clock, new BudgetedVirtualSleeper(clock)),
                new IdleTiming(IDLE, Duration.ofMinutes(2), Duration.ofHours(1), new FixedRandom()), WIP_LIMIT, HOLD_LINE)
                .feedAutomaton(tracker, instance, new SlotLedger(1, clock), { TaskRef ref ->
                    launched << ref
                } as SlotRunner,
                DirtyNotifier.NOOP, DaemonConditionFixtures.closedConditions(), conditions)
    }

    private void ready(int count) {
        def harness = new InMemoryTrackerHarness(tracker)
        (1..count).each {
            def ref = new TaskRef("PROJ-${it}")
            harness.seed(ref, new TaskSnapshot(ref.id(), UntrustedText.tracker('t'), UntrustedText.tracker('b')),
                    new TrackerTaskState.Ready(), AbortFacts.none())
        }
    }

    private int readyCount() {
        tracker.listReady(1000).size()
    }

    private def holdEveryModel() {
        tracker.recordCondition(null, ConditionFixtures.record(scope: ModelScope.ALL), ConditionFixtures.TEXT)
    }

    // Scenario: serve/factory-serve / A recorded hold stops further claims
    def "FR7: under a condition covering every model the feed claims none of ten ready tasks until the condition's time has come"() {
        given:
        ready(10)
        holdEveryModel()
        def feed = feed()

        when: 'cycles run while the condition is in force'
        def states = (1..3).collect { feed.step() }

        then: 'nothing is claimed and each cycle waits'
        states.every { it == FeedState.IDLE_BLOCKED }
        readyCount() == 10

        when: 'the reset instant plus the margin has passed'
        clock.advance(Duration.ofHours(1).plus(ProviderConditions.MARGIN))
        def state = feed.step()

        then:
        state == FeedState.FILLING
        readyCount() == 9
    }

    // Scenario: serve/factory-serve / A second daemon of the same account claims nothing
    def "FR7: a second daemon of the same account reads the condition on its next cycle and claims nothing"() {
        given:
        ready(3)
        holdEveryModel()

        when:
        def state = feed([claude: 'team-a'], InstanceId.generate('other')).step()

        then:
        state == FeedState.IDLE_BLOCKED
        readyCount() == 3
        launched.isEmpty()
    }

    // Scenario: serve/factory-serve / A daemon of another account keeps claiming
    def "FR7: a daemon configured with another account for the executor claims as usual"() {
        given:
        ready(3)
        holdEveryModel()

        when:
        def state = feed([claude: 'team-b']).step()

        then:
        state == FeedState.FILLING
        readyCount() == 2
    }

    // Scenario: serve/factory-serve / A closed condition is seen within one cycle
    def "FR7: a condition a human closed holds nothing on the feed's next cycle"() {
        given:
        ready(3)
        def ref = holdEveryModel()
        def feed = feed()
        assert feed.step() == FeedState.IDLE_BLOCKED

        when:
        tracker.closeCondition(ref)
        def state = feed.step()

        then:
        state == FeedState.FILLING
        readyCount() == 2
    }

    // Scenario: serve/factory-serve / A family condition does not stop the feed
    def "D7: a condition covering one model family does not stop the feed"() {
        given:
        ready(3)
        tracker.recordCondition(null, ConditionFixtures.record(scope: new ModelScope(['opus'])), ConditionFixtures.TEXT)

        when:
        def state = feed().step()

        then:
        state == FeedState.FILLING
        readyCount() == 2
    }

    // Scenario: serve/factory-serve / The conditions are read once per cycle
    def "NFR-P1: a cycle selecting among fifty ready tasks listed the open conditions once"() {
        given:
        ready(50)
        tracker.recordCondition(null, ConditionFixtures.record(scope: new ModelScope(['opus'])), ConditionFixtures.TEXT)

        when:
        def state = feed().step()

        then: 'the cycle asked its hold question before the poll and again before the claim'
        state == FeedState.FILLING
        readyCount() == 49
        listings == 1
    }

    // Bounded: a drain whose hold is ignored loops abandoning its permit without a sleep; the bound
    // fails the feature instead of leaving the run to an outside timeout.
    @Timeout(10)
    def "FR7: a drain under a condition covering every model claims nothing and stops"() {
        given:
        ready(3)
        holdEveryModel()

        when:
        feed().drain()

        then:
        readyCount() == 3
        launched.isEmpty()
        listings == 1
    }
}
