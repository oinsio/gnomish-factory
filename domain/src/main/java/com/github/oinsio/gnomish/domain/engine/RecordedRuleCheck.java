package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.domain.pipeline.SignalSource;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Whether the law of this pickup still holds what the task's record rests on: the rule of every
 * recorded signal, and the stage of a gate (FR15 of add-signal-transitions; design D16, D25). Four
 * records hold such a signal: the pending signal of a gate, the reason of the visit a signal opened,
 * the transition a limit refused, and the arbiter's choice of the law's option on the last round,
 * whose decision commit was lost. The first one with no rule is a pipeline mismatch naming the stage and the signal.
 *
 * <p>The rule is gone when the law holds none for the stage and the signal, or when its rule no
 * longer allows the source that gave the signal: {@link Advancement#holds} answers. A rule that is
 * there with another target or another limit is not gone: a recorded position is never moved by a
 * law change, a gate's approval follows the target the law names today, and a transition already
 * taken may stand at its limit.
 *
 * <p>A gate whose stage left the pipeline has no exit, so it is a mismatch naming the stage. A
 * recorded signal is judged first. The stage of a task that is at a stage is {@link
 * EnginePreflight}'s to find, since it admits the stage it finds.
 *
 * <p>{@link EnginePreflight} raises the mismatch before any port is called. {@link TaskRun} asks
 * before it opens a gate, because an approval of such a gate changes nothing, and {@code take}'s route
 * of a gate asks before it records a checkpoint nobody could approve.
 *
 * <p>Implements FR15 of add-signal-transitions.
 */
public final class RecordedRuleCheck {

    private RecordedRuleCheck() {}

    /**
     * The mismatch of {@code state} with {@code definition}, when a rule its record rests on is gone.
     *
     * @param definition the pipeline of the law bound to this pickup; never null
     * @param state the recorded state; never null
     * @return the mismatch naming the stage and the signal, or the stage a gate lost, or empty when
     *     all the record rests on is there; never null
     */
    public static Optional<EscalationReport.PipelineMismatch> missing(PipelineDefinition definition, TaskState state) {
        return recorded(state)
                .filter(reason -> !Advancement.holds(definition, reason.rule(), reason.source()))
                .findFirst()
                .map(reason -> new EscalationReport.PipelineMismatch(new MismatchCause.RuleGone(reason.rule())))
                .or(() -> staleGate(definition, state));
    }

    private static Optional<EscalationReport.PipelineMismatch> staleGate(
            PipelineDefinition definition, TaskState state) {
        return state.position() instanceof Position.AwaitingApproval(var gate) && !holdsStage(definition, gate)
                ? Optional.of(staleStage(gate))
                : Optional.empty();
    }

    /**
     * Whether the law still holds the stage of the gate {@code gate}. Without it no act opens the gate:
     * the stage has no exit and no rule, so {@link TaskRun} reads no signal line there (design D25).
     */
    static boolean holdsStage(PipelineDefinition definition, String gate) {
        return definition.findStage(gate) != null;
    }

    /**
     * The mismatch of a recorded position naming {@code stage}, which the pipeline no longer declares
     * (FR9). The branch-document mint (design D3): the name came off a recorded position some
     * instance wrote, and no stage of the pipeline vouches for it.
     */
    static EscalationReport.PipelineMismatch staleStage(String stage) {
        return new EscalationReport.PipelineMismatch(new MismatchCause.StaleStage(UntrustedText.branchDocument(stage)));
    }

    /**
     * The recorded signals the task's next step rests on. At a gate that is the pending signal alone:
     * the stage has passed, so what opened its visit decides nothing any more. At a stage the visit
     * counts only when a signal opened it: a visit a return or a decision opened keeps the entry
     * reason and rests on no rule. At the pipeline's end nothing is left to decide.
     */
    private static Stream<EntryReason> recorded(TaskState state) {
        return switch (state.position()) {
            case Position.AwaitingApproval(var gate) ->
                state.pendingSignal().stream().map(pending -> Advancement.reasonAt(gate, pending));
            case Position.AtStage ignored ->
                Stream.of(
                                state.visit().openedBySignal().stream(),
                                RefusedTransition.unfollowed(state).stream(),
                                chosen(state))
                        .flatMap(reasons -> reasons);
            case Position.PipelineEnd ignored -> Stream.of();
        };
    }

    /**
     * The signal the arbiter's recorded choice on the last round gives. The decision commit empties
     * the rounds or records the refusal, so a choice still found here is one the pickup rolls forward
     * ({@link DecisionTransition#resumed}).
     */
    private static Stream<EntryReason> chosen(TaskState state) {
        return state.attempts().reversed().stream()
                .limit(1)
                .flatMap(last -> last.stop() instanceof Stop.DecisionNeeded asked
                        ? DecisionBuilder.chosenSignal(asked).stream()
                                .map(signal -> new EntryReason(new RuleRef(last.stage(), signal), SignalSource.ARBITER))
                        : Stream.of());
    }
}
