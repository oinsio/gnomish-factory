package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.tracker.github.GithubIssueStandIn
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTrackerHarness
import com.github.oinsio.gnomish.app.port.run.ProviderHold
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionTask
import com.github.oinsio.gnomish.app.port.tracker.ConditionTracker
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import groovy.transform.TupleConstructor
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import org.jspecify.annotations.Nullable
import spock.lang.Specification

/**
 * Two instances recording one hold at the same moment converge (NFR-R2 of
 * add-subscription-limit-gate; design D10 and its writers' table; {@code lock-scope.md}, "Writers
 * from different processes"): no recording step has a compare-and-swap behind it, so two recorders
 * of one key may each create a condition task, and every reader folds them into one, whose close
 * closes them all. The two holds share a key and a model scope, so they are one condition (D20).
 *
 * <p>Two {@link com.github.oinsio.gnomish.app.condition.ProviderHoldRecorder}s of two instances,
 * each holding its own task, record two holds of one key on real threads released by one start
 * latch, against the in-memory adapter and the GitHub stand-in (the real {@code GithubTracker} over
 * a dynamic issue registry, one tracker per instance). No scheduling order is a premise
 * ({@code testing.md}): the spec makes both orders that decide the outcome — both list before
 * either writes, so both create; one finishes before the other lists, so the second updates — and
 * races freely in a third posture. Each pair runs {@link #RUNS} times. The spec closes every
 * reference of the folded condition through the port, as {@code ProviderConditionFoldSpec} does.
 */
class ConditionRecordRaceSpec extends Specification {

    static final int RUNS = 20

    private static final Instant NOW = Instant.parse('2026-12-09T12:00:00Z')
    private static final ConditionIdentity HELD = new ConditionIdentity(
    new ConditionKey('claude', ProviderAccounts.DEFAULT_ACCOUNT), new ModelScope(['opus']))
    private static final ProviderHold EARLY = hold(600)
    private static final ProviderHold LATE = hold(900)

    private final VirtualClock clock = new VirtualClock(NOW)
    private @Nullable GithubIssueStandIn github

    def cleanup() {
        github?.stop()
    }

    // Scenario: lifecycle/provider-conditions / Two instances record the same hold at once
    def "NFR-R2: two recorders of one key on #medium, #posture, are read as one condition that one close ends (run #run)"() {
        given: 'two instances, each holding its own task, gated into the posture, and a reader'
        def media = medium == 'in-memory' ? inMemory() : githubStandIn()
        def gates = gates(posture)
        def recorders = [EARLY, LATE].withIndex().collect { hold, i ->
            def recorder = ProviderHoldFixture.recorder(new GatedReads(media.writers[i], gates[i]), clock,
            new InstanceId("instance-${i}", 'abc123'))
            return {
                recorder.record(media.tasks[i], hold)
                gates[i].recorded.call()
            }
        }

        when: 'both record at once'
        race(recorders)
        def listed = media.reader.listConditions()
        def condition = ProviderHoldFixture.conditions(media.reader, clock).read().open(HELD).get()

        then: 'however many condition tasks were created, they are read as one carrying the later hold'
        listed.size() == (CREATED[posture] ?: listed.size())
        listed.size() in [1, 2]
        condition.refs() as Set == listed*.ref() as Set
        condition.resetsAt() == LATE.resetsAt()
        condition.identity() == HELD
        condition.strikes() == 0
        !condition.calledHuman()

        when: 'the folded condition is closed'
        condition.refs().each { media.reader.closeCondition(it) }

        then: 'no condition of the key is open on the medium'
        media.reader.listConditions().isEmpty()
        ProviderHoldFixture.conditions(media.reader, clock).read().open(HELD).isEmpty()

        where:
        [medium, posture, run] << [
            MEDIA,
            CREATED.keySet() as List,
            1..RUNS
        ].combinations()
    }

    private static final List<String> MEDIA = [
        'in-memory',
        'GitHub stand-in'
    ]

    /** The condition tasks each posture creates; none named where the threads race freely. */
    private static final Map<String, Integer> CREATED = [
        'both read before either writes': 2,
        'one records before the other reads': 1,
        'free race': null,
    ]

    /** Each recorder's gates: around its listing, and after its recording. */
    private static List<Map<String, Closure<?>>> gates(String posture) {
        def none = {}
        if (posture == 'both read before either writes') {
            def barrier = new CyclicBarrier(2)
            def together = [before: none, after: {
                    barrier.await(60, TimeUnit.SECONDS)
                }, recorded: none]
            return [together, together]
        }
        def first = new CountDownLatch(posture == 'free race' ? 0 : 1)
        [
            [before: none, after: none, recorded: { first.countDown() }],
            [before: {
                    assert first.await(60, TimeUnit.SECONDS)
                }, after: none, recorded: none],
        ]
    }

    /** Runs both recorders on real threads released together, and waits for both. */
    private static void race(List<Closure<?>> recorders) {
        def start = new CountDownLatch(1)
        def failures = new ConcurrentLinkedQueue<Throwable>()
        def threads = recorders.collect { recorder ->
            Thread.start {
                try {
                    start.await()
                    recorder.call()
                } catch (Throwable failure) {
                    failures.add(failure)
                }
            }
        }
        start.countDown()
        threads.each { it.join(TimeUnit.SECONDS.toMillis(60)) }
        assert threads.every { !it.alive }
        assert failures.isEmpty()
    }

    /** One in-memory tracker, the medium both instances and the reader share. */
    private static Map inMemory() {
        def tracker = new InMemoryTracker()
        def harness = new InMemoryTrackerHarness(tracker)
        def tasks = (0..1).collect { i ->
            def ref = new TaskRef("task-${i}")
            harness.seedWorkingWithClaim(tracker, ref, "instance-${i}")
            ref
        }
        [writers: [tracker, tracker], reader: tracker, tasks: tasks]
    }

    /** One GitHub repository, and a real tracker over it for each instance and for the reader. */
    private Map githubStandIn() {
        def standIn = github = new GithubIssueStandIn()
        def trackers = [
            'instance-0',
            'instance-1',
            'reader'
        ].collect {
            standIn.tracker(it)
        }
        [writers: trackers.take(2), reader: trackers[2], tasks: (0..1).collect {
                standIn.openIssue()
            }]
    }

    /** A hold of the one identity the race is about (D20: one key and one scope is one condition). */
    private static ProviderHold hold(long seconds) {
        new ProviderHold('claude', InfrastructureReason.QUOTA, NOW.plusSeconds(seconds), HELD.scope())
    }

    /** A recorder's tracker whose listing runs between the gates of its posture. */
    @TupleConstructor
    private static final class GatedReads implements ConditionTracker {

        @Delegate
        final ConditionTracker tracker
        final Map<String, Closure<?>> gates

        @Override
        List<ConditionTask> listConditions() {
            gates.before.call()
            def listed = tracker.listConditions()
            gates.after.call()
            listed
        }
    }
}
