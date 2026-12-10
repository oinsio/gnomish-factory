package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.lease.LeaseThresholds
import com.github.oinsio.gnomish.app.lease.Reaper
import com.github.oinsio.gnomish.app.lease.StalenessMemory
import com.github.oinsio.gnomish.app.lease.VirtualMonotonicTime
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.pipeline.TrackerConfig
import java.time.Duration
import spock.lang.Timeout

/**
 * M4 and G4 of add-subscription-limit-gate measured end to end (task 12.2): a real {@code serve
 * --drain} of factory A, on the account {@code default}, meets the hold of every model and releases
 * its task; the standing reaper's sweep — {@link Reaper} over a {@link StalenessMemory} with the
 * thresholds {@link LeaseThresholds} derives from the project's tracker section, as {@code
 * TakeHeartbeat.forRun} builds them, ticking once per beat interval on a virtual monotonic clock —
 * returns it; and a real {@code serve --drain} of factory B, configured with {@code team-b} for the
 * same executor over a clone of its own, claims it ahead of four fresh tasks and finishes it. The
 * fixture is {@link ProviderConditionFlowSpecBase}'s.
 *
 * <p>Implements M4, G4 of add-subscription-limit-gate.
 */
@Timeout(300)
class ProviderConditionTwoAccountsSpec extends ProviderConditionFlowSpecBase {

    private static final ConditionIdentity EVERY_MODEL = new ConditionIdentity(KEY, ModelScope.ALL)

    /** The project's tracker section: it names no heartbeat, so the lease thresholds are the defaults. */
    private static final TrackerConfig LEASE = new TrackerConfig('github', 3)

    private final VirtualMonotonicTime monotonic = new VirtualMonotonicTime()
    private final Reaper reaper = new Reaper(tracker,
    new StalenessMemory(monotonic, LeaseThresholds.reassignment(LEASE), LeaseThresholds.windowGrace(LEASE)))

    /** Factory A drains the one ready task, its round meets the hold of every model; four fresh tasks then arrive. */
    private ConditionRecord heldByFactoryA() {
        playing('quota-all-models')
        drain('home-a')
        def recorded = theCondition()
        assert recorded.identity() == EVERY_MODEL
        assert launched().size() == 1
        assert tracker.fetchTask(REF).state() instanceof TrackerTaskState.Working
        fresh(4).each { seedReady(it) }
        recorded
    }

    /** The standing reaper over {@code span}: a sweep at once unless {@code sweepAtOnce} is false, then one per beat interval. */
    private void reaperRunsFor(Duration span, boolean sweepAtOnce = true) {
        if (sweepAtOnce) {
            reaper.reapOnce([])
        }
        def interval = LEASE.heartbeatInterval()
        (span.dividedBy(interval)).times {
            monotonic.advance(interval)
            serveClock.advance(interval)
            reaper.reapOnce([])
        }
    }

    /** Factory B, on {@code team-b} for the same executor, drains over its own clone; the tasks it claimed, in order. */
    private List<TaskRef> factoryBDrains(List<TaskRef> refs) {
        playing('plain-round')
        claimOrder(refs) {
            drain('home-b', [claude: 'team-b'], ownClone('clone-b'))
        }
    }

    /**
     * The tasks of {@code refs} claimed while {@code action} runs, in claim order. The tracker's claim
     * gate runs before each claim and snapshots every task's claim count; the task whose count grew
     * between two snapshots is the one claimed. A drain of one slot claims one task at a time, so the
     * order is the feed's own, not the threads'.
     */
    private List<TaskRef> claimOrder(List<TaskRef> refs, Closure action) {
        List<Map<TaskRef, Integer>> snapshots = [].asSynchronized()
        harness.armClaimGate {
            snapshots << claimCounts(refs)
        }
        try {
            action()
        } finally {
            harness.disarmClaimGate()
        }
        snapshots << claimCounts(refs)
        (1..<snapshots.size()).collect { int i ->
            refs.find { snapshots[i][it] > snapshots[i - 1][it] }
        }
    }

    private Map<TaskRef, Integer> claimCounts(List<TaskRef> refs) {
        refs.collectEntries { [(it): claims([it])] }
    }

    // Scenario: serve/factory-serve / Another account's daemon takes the held task first
    // Scenario: serve/factory-serve / A daemon of another account keeps claiming
    def "G4: once the reaper has returned the interrupted task, a factory on another account claims it first and finishes it"() {
        given: 'A\'s hold recorded and four fresh tasks ready'
        def recorded = heldByFactoryA()
        def refs = [REF] + fresh(4)

        when: 'the standing reaper runs until the deadline of a released claim'
        reaperRunsFor(LeaseThresholds.windowGrace(LEASE))

        then: 'the interrupted task is ready again, held by A\'s condition, which is still in force'
        tracker.fetchTask(REF).state() instanceof TrackerTaskState.Ready
        tracker.listReady(10).find { it.ref() == REF }.heldBy() == EVERY_MODEL
        theCondition() == recorded

        when: 'factory A drains again: its own account is held'
        drain('home-a')

        then: 'it claims nothing and launches nothing'
        claims(refs) == 1
        launched().size() == 1

        when: 'factory B drains with a plain agent'
        def order = factoryBDrains(refs)

        then: 'its first claim is the interrupted task, ahead of the four fresh ones, and then it works the queue'
        order.first() == REF
        order.toSet() == refs.toSet()
        order.size() == refs.size()
        launched().size() == refs.size()

        and: 'the interrupted task is finished, its one recorded round the attempt it had'
        tracker.fetchTask(REF).state() instanceof TrackerTaskState.Finished
        recordedRounds(REF) == ['gnomish: round build#0']

        and: 'A\'s condition is untouched: B\'s rounds are not covered by it and recorded nothing'
        tracker.listConditions().size() == 1
        theCondition() == recorded
        noneEscalated(refs)
    }

    def "M4: a factory on another account claims the interrupted task on its first feed cycle after the reaper has returned it"() {
        given: 'A\'s hold recorded and four fresh tasks ready'
        heldByFactoryA()
        def refs = [REF] + fresh(4)

        when: 'the standing reaper sweeps once per beat interval until one sweep returns the interrupted task'
        reaper.reapOnce([])
        def before = []
        while (!(tracker.fetchTask(REF).state() instanceof TrackerTaskState.Ready) && before.size() < 10) {
            before << tracker.fetchTask(REF).state()
            reaperRunsFor(LEASE.heartbeatInterval(), false)
        }

        then: 'every sweep before the returning one left it Working; the returning one came at the window grace'
        tracker.fetchTask(REF).state() instanceof TrackerTaskState.Ready
        before.size() == LeaseThresholds.windowGrace(LEASE).dividedBy(LEASE.heartbeatInterval())
        before.every { it instanceof TrackerTaskState.Working }

        when: 'factory B drains on its first cycle after that sweep'
        def order = factoryBDrains(refs)

        then: 'its first claim is the interrupted task, ahead of the fresh ones, and it finishes it'
        order.first() == REF
        tracker.fetchTask(REF).state() instanceof TrackerTaskState.Finished
        recordedRounds(REF) == ['gnomish: round build#0']
        noneEscalated(refs)
    }
}
