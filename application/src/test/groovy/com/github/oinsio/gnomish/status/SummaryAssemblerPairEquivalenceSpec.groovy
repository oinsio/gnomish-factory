package com.github.oinsio.gnomish.status

import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.app.take.TaskSummaryAssembler
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.EngineEvent
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TokenUsage
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.Snapshots
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.Unpriced
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import spock.lang.Specification

/**
 * The declared sync pair of design D8: {@link TaskSummaryAssembler} (serve/take, over a terminal
 * {@code TakeResult}) and {@link SummaryAccumulatorListener} (manual run, over the engine's event
 * stream). Their invariant is that equivalent facts produce an equivalent summary — an operator
 * reading two log files must not have to know which mode wrote which.
 *
 * <p>The facts are derived once, by {@code TaskSummary.of} (design D4 of
 * fix-untruthful-operator-reports); what is kept in step by hand is each end's mapping of its
 * source onto the four outcome families and their park reasons, so this spec is what stands in for
 * a compiler: it feeds one {@code TaskState} into both ends through the mode-specific value each
 * one actually consumes and compares the rendered lines. Wall time is
 * excluded from the comparison and only from that — it is measured, not derived, so the two ends
 * cannot agree on it by construction.
 *
 * <p>Implements FR3, D8 of harden-logging-observability.
 */
class SummaryAssemblerPairEquivalenceSpec extends Specification {

    private static final String TASK_ID = 'manual-20260716-143502-x7'

    private LogCaptureSupport capture

    def setup() {
        capture = LogCaptureSupport.attach(AnchorLog)
    }

    def cleanup() {
        capture.detach()
    }

    private static TaskState state(Position position = new Position.AtStage('implement')) {
        StartStates.inFirstVisit(position, 2, [], Snapshots.executed(['sonnet': new TokenUsage(11, 22, 33, 44)]), ExecutorVersions.none())
    }

    /** The rendered summary minus the one component the two ends measure independently. */
    private static String withoutWall(String message) {
        message.replaceFirst(/, wall=[^,]+/, '')
    }

    // D8: one state, both ends, every outcome family the two share. REVOKED is deliberately absent
    // — a manual run holds no claim, so nothing can revoke it (the pair's one asymmetry, recorded
    // at both ends).
    def "both assemblers describe a #family terminal identically"() {
        given: 'one pickup holder, which sees the run before either end reads it, as in every mode'
        def holder = new PickupHolder()
        def listener = new SummaryAccumulatorListener(holder)
        def events = [
            new EngineEvent.RunStarted(TASK_ID, new Position.AtStage('implement'), 0, UsageSnapshot.EMPTY),
            new EngineEvent.TaskFinished(TASK_ID, engineOutcome)
        ]

        when: 'the manual-run end assembles from the engine bookends'
        events.each { holder.onEvent(it); listener.onEvent(it) }

        and: 'the serve/take end assembles from the terminal result of the same run'
        AnchorLog.taskSummary(new TaskSummaryAssembler(holder).assemble(TASK_ID, takeResult, Duration.ofSeconds(9)))

        then: 'two lines, differing in nothing but the measured wall time'
        capture.list.size() == 2
        withoutWall(capture.list[0].formattedMessage) == withoutWall(capture.list[1].formattedMessage)
        capture.list[0].level == capture.list[1].level

        where:
        family | engineOutcome | takeResult
        'delivered' | new TaskOutcome.Completed(state(), FinalContextFixture.ANY) |
                new TakeResult.Delivered(state(), 'done')
        'checkpoint park' | new TaskOutcome.Paused(state(), FinalContextFixture.ANY, 'implement') |
                new TakeResult.AwaitingHuman(state(), ParkReason.CHECKPOINT, 'paused at a checkpoint')
        'escalation park' | new TaskOutcome.Escalated(state(), FinalContextFixture.ANY, new EscalationReport.AttemptsExhausted(3)) |
                new TakeResult.AwaitingHuman(state(), ParkReason.ESCALATION, 'attempts exhausted')
        'aborted' | new TaskOutcome.Aborted(state(), FinalContextFixture.ANY, new AttemptKey(TASK_ID, 'implement', 2), UntrustedText.subprocess('push failed')) |
                new TakeResult.Aborted(state(), UntrustedText.subprocess('push failed'))
    }

    // FR1 of make-checkpoint-gate-durable: a checkpoint at a gate names the stage that passed on
    //     both ends, not on one.
    def "both assemblers name the gate's stage for a checkpoint park"() {
        given:
        def listener = new SummaryAccumulatorListener(new PickupHolder())
        def gate = state(new Position.AwaitingApproval('release'))

        when:
        listener.onEvent(new EngineEvent.RunStarted(TASK_ID, gate.position(), 0, UsageSnapshot.EMPTY))
        listener.onEvent(new EngineEvent.TaskFinished(TASK_ID, new TaskOutcome.Paused(gate, FinalContextFixture.ANY, 'release')))
        AnchorLog.taskSummary(new TaskSummaryAssembler(new PickupHolder()).assemble(TASK_ID,
                new TakeResult.AwaitingHuman(gate, ParkReason.CHECKPOINT, 'paused at a checkpoint'), Duration.ofSeconds(9)))

        then:
        capture.list.size() == 2
        withoutWall(capture.list[0].formattedMessage) == withoutWall(capture.list[1].formattedMessage)
        capture.list[0].formattedMessage.contains('stage=release')
    }

    // D8: the pair's shape invariant, not just its wording — a task that finished the pipeline
    // must lose its stage on both ends, not on one.
    def "both assemblers render a finished pipeline the same way"() {
        given:
        def listener = new SummaryAccumulatorListener(new PickupHolder())

        when:
        listener.onEvent(new EngineEvent.RunStarted(TASK_ID, new Position.PipelineEnd(), 0, UsageSnapshot.EMPTY))
        listener.onEvent(new EngineEvent.TaskFinished(TASK_ID, new TaskOutcome.Completed(state(new Position.PipelineEnd()), FinalContextFixture.ANY)))
        AnchorLog.taskSummary(new TaskSummaryAssembler(new PickupHolder()).assemble(TASK_ID,
                new TakeResult.Delivered(state(new Position.PipelineEnd()), 'done'), Duration.ofSeconds(9)))

        then:
        capture.list.size() == 2
        withoutWall(capture.list[0].formattedMessage) == withoutWall(capture.list[1].formattedMessage)
        capture.list[0].formattedMessage.contains('stage=pipelineEnd')
    }
}
