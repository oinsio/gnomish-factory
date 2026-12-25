package com.github.oinsio.gnomish.app.take

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.RunOrder
import com.github.oinsio.gnomish.app.TakeOrder
import com.github.oinsio.gnomish.app.branch.BranchRecoveryFailedException
import com.github.oinsio.gnomish.app.port.tracker.*
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.pipeline.*
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import spock.lang.Specification
/**
 * TakeCrashAbort: the crash arm of the infrastructure-abort protocol (task 5.3) — an uncaught
 * RuntimeException of a post-claim take run is funneled into the same best-effort AbortHandler
 * call an engine Aborted outcome makes, so the claim is released (recordAbort, Working -> Ready)
 * or parked at the K fuse and the run exits 12 or 13, never a bare 1. Covers the below-fuse and
 * fuse-trip branches and the best-effort abort-facts read that tolerates a dead tracker.
 *
 * FR14, NFR-R2, D3, D16 of add-tracker-port.
 */
class TakeCrashAbortSpec extends Specification {

    private static final TaskRef REF = new TaskRef('PROJ-1')
    private static final InstanceId INSTANCE = new InstanceId('gnomish', 'ab12cd')
    private static final Clock CLOCK = Clock.fixed(Instant.parse('2026-07-24T10:00:00Z'), ZoneOffset.UTC)
    private static final int THRESHOLD = 3

    private Tracker tracker = Mock()
    private AbortHandler abortHandler = new AbortHandler(tracker, CLOCK)
    /** The state the task branch records: two rounds, at a stage past the pipeline's first. */
    private static final TaskState RECORDED = RecordedStateFixtures.twoRoundsAtReview('PROJ-1')
    private List<Object> reads = []
    private TakeCrashAbort crashAbort = new TakeCrashAbort(new AbortFuse(abortHandler, THRESHOLD),
    RecordedStateFixtures.answering(RECORDED, reads))

    private static PipelineDefinition pipeline() {
        def stage = new StageDefinition(
                'build', 'purpose', [], [],
                new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
                'instructions.md', [],
                new AutonomyLimits(3), AdvancementMode.AUTO)
        new PipelineDefinition('1', new AutonomyLimits(3), [stage])
    }

    private TakeOrder order(TrackerTask task) {
        new TakeOrder(new RunOrder(Path.of('/tmp/clone'), null, pipeline(), false),
                task, tracker, INSTANCE)
    }

    private static TrackerTask claimedTask(AbortFacts facts) {
        new TrackerTask(
                REF, new TaskSnapshot('PROJ-1', UntrustedText.tracker('title'), UntrustedText.tracker('body')),
                new TrackerTaskState.Working(INSTANCE.value()), facts, false)
    }

    // FR14 "Runner crash is an abort", D16 "never a bare 1": below the fuse, a crash records the
    // abort (Working -> Ready) and returns Aborted carrying the crash's type/message as the cause;
    // FR16 of fix-untruthful-operator-reports (D14): the reported final state is the one the task
    // branch records, read in the factory clone before the abort, never an invented stage start.
    def "a crash below the fuse records the abort and returns Aborted carrying the crash cause"() {
        given: 'the tracker reports no prior aborts for the claimed task'
        tracker.fetchTask(REF) >> claimedTask(AbortFacts.none())

        when:
        def result = crashAbort.onCrash(order(claimedTask(AbortFacts.none())),
                new IllegalStateException('git worktree add exploded'))

        then: 'the abort is recorded, the fuse never parks, and the result is Aborted'
        1 * tracker.recordAbort(REF, _)
        0 * tracker.park(*_)
        result instanceof TakeResult.Aborted
        def aborted = result as TakeResult.Aborted
        aborted.cause().contains('uncaught exception during the take run')
        aborted.cause().contains('git worktree add exploded')
        aborted.finalState() == RECORDED

        and: 'the state was read once, in the factory clone, by the task id'
        reads == [
            [
                Path.of('/tmp/clone'),
                'PROJ-1'
            ]
        ]
    }

    // FR16 of fix-untruthful-operator-reports (D14): the read runs before the abort protocol, so the
    // protocol itself is unchanged and a dying tracker cannot cost the result its state.
    def "FR16: the recorded state is read before the abort is written"() {
        given:
        List<String> steps = []
        def abort = new TakeCrashAbort(new AbortFuse(abortHandler, THRESHOLD), new RecordedStateRead(
                        [readRecordedState: { Path clone, String taskId ->
                                steps << 'read'
                                Optional.of(RECORDED)
                            }] as com.github.oinsio.gnomish.app.port.git.TaskStoreGit))
        tracker.fetchTask(REF) >> claimedTask(AbortFacts.none())
        tracker.recordAbort(REF, _) >> {
            steps << 'abort'
        }

        when:
        abort.onCrash(order(claimedTask(AbortFacts.none())), new IllegalStateException('boom'))

        then:
        steps == ['read', 'abort']
    }

    // FR16 of fix-untruthful-operator-reports (D14): a task with no recorded state — no register, or
    // a registered commit with no state envelope — aborts with no state, never a made-up one.
    def "FR16: a task the branch records no state for aborts with no state"() {
        given:
        def abort = new TakeCrashAbort(new AbortFuse(abortHandler, THRESHOLD), RecordedStateFixtures.answering(null))
        tracker.fetchTask(REF) >> claimedTask(AbortFacts.none())

        when:
        def result = abort.onCrash(order(claimedTask(AbortFacts.none())), new IllegalStateException('boom'))

        then:
        1 * tracker.recordAbort(REF, _)
        (result as TakeResult.Aborted).finalState() == null
    }

    // FR16 of fix-untruthful-operator-reports (D14): at the fuse the park carries the recorded state too.
    def "FR16: a crash that trips the fuse parks with the recorded state"() {
        given:
        def facts = new AbortFacts(THRESHOLD - 1, Instant.parse('2026-07-24T09:00:00Z'))
        tracker.fetchTask(REF) >> claimedTask(facts)

        when:
        def result = crashAbort.onCrash(order(claimedTask(facts)), new RuntimeException('salvage push failed'))

        then:
        1 * tracker.park(REF, ParkReason.INFRA, _ as String)
        (result as TakeResult.AwaitingHuman).finalState() == RECORDED
    }

    // FR14, NFR-C1: a crash whose prior abort count reaches the threshold once incremented trips
    // the fuse — park(INFRA) instead of recordAbort — exiting 13 rather than 12.
    def "a crash that reaches the threshold trips the fuse and parks INFRA"() {
        given: 'a prior abort count one below the threshold'
        def facts = new AbortFacts(THRESHOLD - 1, Instant.parse('2026-07-24T09:00:00Z'))
        tracker.fetchTask(REF) >> claimedTask(facts)

        when:
        def result = crashAbort.onCrash(order(claimedTask(facts)),
                new RuntimeException('salvage push failed'))

        then:
        0 * tracker.recordAbort(*_)
        1 * tracker.park(REF, ParkReason.INFRA, { String report ->
            report.contains('salvage push failed')
        })
        result instanceof TakeResult.AwaitingHuman
        (result as TakeResult.AwaitingHuman).reason() == ParkReason.INFRA
    }

    // FR14 of harden-task-branch-contract: the two categories of the unified accounting are
    // separated at the crash boundary — a failed branch repair names itself on the way up, even
    // wrapped by a layer above it, and everything else is an instance crash
    def "a crash carrying a failed branch repair spends the recovery category (#description)"() {
        given:
        tracker.fetchTask(REF) >> claimedTask(AbortFacts.none())
        def repairFailure = new BranchRecoveryFailedException(
                'PROJ-1', new BranchShape.Run(new RunState.Parked()), new IllegalStateException('park write failed'))

        when:
        crashAbort.onCrash(order(claimedTask(AbortFacts.none())), crash(repairFailure))

        then:
        1 * tracker.recordAbort(REF, { it.category() == expected })

        where:
        description | crash | expected
        'thrown directly' | { Throwable cause ->
            cause
        } | RecoveryCause.RECOVERY_FAILURE
        'wrapped by a layer' | { Throwable cause ->
            new RuntimeException('while resuming', cause)
        } | RecoveryCause.RECOVERY_FAILURE
        'an ordinary crash' | { Throwable cause ->
            new IllegalStateException('worktree exploded')
        } | RecoveryCause.INSTANCE_CRASH
    }

    // FR14, FR15, NFR-O2 of harden-task-branch-contract: the repair that spends the last attempt of
    //     the unified budget quarantines the task for a human with a report that stands alone — the
    //     shape that could not be converged, what the repair died of, and the attempts consumed
    // Scenario: lifecycle/task-branch-contract / Exhausted budget quarantines with history
    def "a failed repair that exhausts the budget parks INFRA naming the shape, the diagnosis and every attempt"() {
        given: 'two crashed runs already on record, so this failed repair spends the last attempt'
        def facts = new AbortFacts(THRESHOLD - 1, Instant.parse('2026-07-24T09:00:00Z'), 0)
        tracker.fetchTask(REF) >> claimedTask(facts)
        def repairFailure = new BranchRecoveryFailedException(
                'PROJ-1', new BranchShape.Run(new RunState.Parked()), new IllegalStateException('park write failed'))
        String report = null

        when:
        def result = crashAbort.onCrash(order(claimedTask(facts)), repairFailure)

        then: 'the task moves to the needs-human status, no further abort is recorded'
        0 * tracker.recordAbort(*_)
        1 * tracker.park(REF, ParkReason.INFRA, _ as String) >> { TaskRef ref, ParkReason reason, String text ->
            report = text
        }
        result instanceof TakeResult.AwaitingHuman

        and: 'the report names the shape, the diagnosis and the attempts consumed, by category'
        report.contains('Parked')
        report.contains('park write failed')
        report.contains('3 consecutive automatic attempts')
        report.contains('2 crashed runs')
        report.contains('1 failed branch repairs')
    }

    // NFR-R2: a dead tracker is itself a plausible crash cause and must never turn the abort into a
    // bare 1 — an abort-facts read that throws is treated as none(), so the crash still aborts.
    // Scenario: observability/factory-logging / Fabricated default is attributed
    def "a crash whose abort-facts read fails is treated as none and still aborts"() {
        given: 'the abort-facts read itself throws, as a fully dead tracker would'
        tracker.fetchTask(REF) >> {
            throw new RuntimeException('tracker unreachable')
        }

        when:
        def result = null
        def events = LogCaptureSupport.capture(TakeCrashAbort, Level.WARN) {
            result = crashAbort.onCrash(order(claimedTask(AbortFacts.none())),
            new RuntimeException('boom'))
        }

        then: 'with no facts to read the fuse counts the first abort and records it'
        noExceptionThrown()
        1 * tracker.recordAbort(REF, _)
        0 * tracker.park(*_)
        result instanceof TakeResult.Aborted

        and: 'the degrade is not silent: the reset streak is named at WARN with the failure attached'
        def warn = events.find { it.level == Level.WARN }
        warn != null
        warn.formattedMessage.startsWith(OperatorEvent.ABORT_FACTS_UNREADABLE.head())
        warn.formattedMessage.contains('PROJ-1')
        warn.formattedMessage.contains('first abort in the streak')
        warn.throwableProxy.message == 'tracker unreachable'
    }

    // FR16, D14 of fix-untruthful-operator-reports: a crash whose read of the recorded state fails
    //     still aborts; its result carries no state, its summary claims the outcome and the wall
    //     time only, and one coded WARN names the task and the failed read
    // Scenario: observability/factory-logging / A result with no readable state claims none
    def "FR16: a crash whose state read fails aborts with no state, a stateless summary and one warning"() {
        given:
        def abort = new TakeCrashAbort(new AbortFuse(abortHandler, THRESHOLD),
                RecordedStateFixtures.failing(new IllegalStateException('register read cut off')))
        tracker.fetchTask(REF) >> claimedTask(AbortFacts.none())

        when:
        def result = null
        def events = LogCaptureSupport.capture(RecordedStateRead, Level.WARN) {
            result = abort.onCrash(order(claimedTask(AbortFacts.none())), new IllegalStateException('boom'))
        }
        def summary = new TaskSummaryAssembler(new com.github.oinsio.gnomish.status.PickupHolder())
                .assemble('PROJ-1', result as TakeResult, java.time.Duration.ofSeconds(8))

        then: 'the abort protocol ran unchanged'
        noExceptionThrown()
        1 * tracker.recordAbort(REF, _)
        (result as TakeResult.Aborted).finalState() == null

        and: 'the summary names the outcome and the wall time, no stage, zero rounds and no tokens'
        summary.outcome() == com.github.oinsio.gnomish.status.TaskSummary.Outcome.ABORTED
        summary.wall() == java.time.Duration.ofSeconds(8)
        summary.stage() == null
        summary.pickupUsage().rounds() == 0
        summary.taskUsage().rounds() == 0
        summary.taskUsage().byRole().isEmpty()

        and: 'one warning names the task and the failed read'
        events.size() == 1
        events[0].level == Level.WARN
        events[0].formattedMessage.startsWith(OperatorEvent.SUMMARY_STATE_UNREADABLE.head())
        events[0].formattedMessage.contains('PROJ-1')
        events[0].throwableProxy.message == 'register read cut off'
    }
}
