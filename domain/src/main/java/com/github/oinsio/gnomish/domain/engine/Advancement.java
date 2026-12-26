package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.domain.pipeline.Signal;
import com.github.oinsio.gnomish.domain.pipeline.SignalSource;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import com.github.oinsio.gnomish.domain.pipeline.StageExit;
import com.github.oinsio.gnomish.domain.pipeline.TransitionLimits;
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule;
import org.jspecify.annotations.Nullable;

/**
 * The one chooser of a position in a pipeline (FR8): where a task starts ({@link #start}), the
 * exit of a stage ({@link #afterGate}), the {@link Position} a pass of a stage leaves the task at
 * ({@link #positionAfter}), and where a signal leads ({@link #positionOn}). Kept out of {@link Engine} so the driver loop stays small
 * and under the file-size cap; a stateless bag of static helpers, holding nothing.
 *
 * <p>{@link #start} is the single owner of the start position (design D5 of
 * model-task-run-aggregate): the first stage of the pipeline, or the stage a manual run names. Every
 * way of starting a task — the tracker claim, the manual run, and the readers that resume a branch
 * with no recorded state yet — takes it from here, through {@link TaskState#atStart} or, where only
 * the stage is wanted, directly; nothing else spells the pipeline's first stage.
 *
 * <p>{@link #positionAfter} is the single owner of "what a pass leaves as position" (design D7 of
 * make-checkpoint-gate-durable): the round commit records it, and the approval of a gate reaches
 * its {@code AUTO} branch, {@link #afterGate}, only through {@link TaskState#approved}; the
 * pass reaches it only through {@link TaskState#recordPassAndAdvance}.
 *
 * <p>{@link #positionOn} is the single owner of "where a signal leads" (design D16 of
 * add-signal-transitions): a chosen position, a refusal naming the limit that stops the transition,
 * or no rule. The pass transition of {@link TaskState} and {@link TaskRun#handle} take its answer;
 * {@link TaskState}'s {@code signalled} transitions take their position from its {@link
 * PositionChoice.Chosen}.
 *
 * <p>Implements FR8 of add-stage-engine; FR1, FR3 of make-checkpoint-gate-durable; FR8 of
 * model-task-run-aggregate; FR2, FR6, FR7 of add-signal-transitions.
 */
public final class Advancement {

    private Advancement() {}

    /**
     * The position a new task starts at: the first stage of {@code definition}'s declared order
     * (FR8 of model-task-run-aggregate, design D5).
     *
     * @param definition the pipeline the task runs; never null, never without a stage
     * @return the start position; never null
     */
    public static Position.AtStage start(PipelineDefinition definition) {
        return new Position.AtStage(definition.stages().getFirst().name());
    }

    /**
     * The position a manual run that names {@code stageName} starts at: that stage of {@code
     * definition} (FR8 of model-task-run-aggregate, design D5). The caller reports a name the
     * pipeline does not declare to its operator in its own words; this refuses one that reaches it.
     *
     * @param definition the pipeline the task runs; never null
     * @param stageName the stage the run names; must be a stage of {@code definition}
     * @return the start position at the named stage; never null
     * @throws IllegalArgumentException if {@code definition} declares no stage of that name
     */
    public static Position.AtStage start(PipelineDefinition definition, String stageName) {
        for (StageDefinition stage : definition.stages()) {
            if (stage.name().equals(stageName)) {
                return new Position.AtStage(stage.name());
            }
        }
        throw new IllegalArgumentException("the pipeline declares no stage named '" + stageName + "'");
    }

    /**
     * Where a pass of {@code stage} leaves the task, decided by the stage's advancement mode. A
     * {@code MANUAL} stage leaves the task <em>at the gate</em>, {@link Position.AwaitingApproval}
     * naming the stage that passed, never past it: the position is the gate, so no tip ever says
     * "continue" before the approval that allows it is recorded (FR1 of
     * make-checkpoint-gate-durable, design D1, which reversed the earlier mode-blind rule). An
     * {@code AUTO} stage leaves it at its exit ({@link #afterGate}). The pass transition, {@link
     * TaskState#recordPassAndAdvance}, asks this to decide what a passing round's own commit records
     * (FR4 of harden-task-branch-contract; D6 of model-task-run-aggregate); no other caller does.
     *
     * @param definition the pipeline whose main line and side stages are read; never null
     * @param stage the stage that just passed; never null
     * @return the position the pass leaves the task at; never null
     */
    static Position positionAfter(PipelineDefinition definition, StageDefinition stage) {
        return switch (stage.advancement()) {
            case MANUAL -> new Position.AwaitingApproval(stage.name());
            case AUTO -> afterGate(definition, stage);
        };
    }

    /**
     * The exit of {@code stage}: where a pass with no signal leaves the task, the stage's own
     * advancement mode aside (row 2 of add-signal-transitions; FR8). A side stage leaves by its
     * declared {@code exit:}, to {@link Position.AtStage} the stage it names or the explicit {@link
     * Position.PipelineEnd}; a main-line stage to the next stage of the main line, or the pipeline
     * end when it is the last (design D2 of add-signal-transitions). This is the {@code AUTO} branch
     * of {@link #positionAfter} and the position an approved gate moves to; the approval reaches it
     * only through {@link TaskState#approved} (design D2, D7 of make-checkpoint-gate-durable). Matches
     * by name, so it resolves against the pipeline the run is driving even if {@code stage} is a
     * different instance; a stage the pipeline does not declare has nothing after it.
     *
     * @param definition the pipeline whose main line and side stages are read; never null
     * @param stage the stage the task moves past; never null
     * @return the following position; never null and never a gate
     * @throws IllegalStateException when {@code stage} is a side stage that declares no exit, which
     *     the load checks refuse
     */
    static Position afterGate(PipelineDefinition definition, StageDefinition stage) {
        for (StageDefinition side : definition.sideStages()) {
            if (side.name().equals(stage.name())) {
                return exitOf(side);
            }
        }
        var stages = definition.stages();
        for (int i = 0; i + 1 < stages.size(); i++) {
            if (stages.get(i).name().equals(stage.name())) {
                return new Position.AtStage(stages.get(i + 1).name());
            }
        }
        return new Position.PipelineEnd();
    }

    private static Position exitOf(StageDefinition side) {
        return switch (side.exit()) {
            case StageExit.ToStage(var target) -> new Position.AtStage(target);
            case StageExit.End ignored -> new Position.PipelineEnd();
            case null -> throw new IllegalStateException("the side stage '" + side.name() + "' declares no exit");
        };
    }

    /**
     * The position a signal given at {@code stage} by {@code source} chooses, judged against {@code
     * counts} (design D1, D6 of add-signal-transitions): the rule of the stage for the signal that
     * allows the source, looked up over the main line and the side stages, leads to its target
     * ({@link PositionChoice.Chosen}) unless one more transition would exceed the rule's limit,
     * {@link TransitionLimits#ruleLimitFor}, or the task limit ({@link PositionChoice.Refused}, the
     * rule limit named first); with no such rule the answer is {@link PositionChoice.NoRule}.
     *
     * <p>The one answer to "where does this signal lead" (design D16): the pass transition of {@link
     * TaskState} asks it for a stage's signal (rows 13 and 14), {@link TaskRun#handle} for the signal
     * of an arbiter's decision (rows 17, 18) and of a human's reply (rows 19, 22). The stage's
     * advancement mode does not enter: a signalled pass of a {@code manual} stage stops at its gate
     * (row 15), which is the pass transition's concern.
     *
     * @param definition the pipeline whose law and limits are read; never null
     * @param stage the name of the stage the signal is given at; never null
     * @param signal the signal given; never null
     * @param source who gave it; never null
     * @param counts the transition counts the transition is judged against: for a human's signal,
     *     the counts after the reset its act makes; never null
     * @return the chosen target, the refusal naming the limit, or no rule; never null
     */
    static PositionChoice positionOn(
            PipelineDefinition definition, String stage, Signal signal, SignalSource source, TransitionCounts counts) {
        var declared = definition.findStage(stage);
        var rule = declared == null ? null : ruleOf(declared, signal, source);
        if (rule == null) {
            return new PositionChoice.NoRule();
        }
        var ref = new RuleRef(stage, rule.signal());
        var limits = definition.transitionLimits();
        int ruleLimit = limits.ruleLimitFor(rule);
        if (counts.ofRule(ref) >= ruleLimit) {
            return new PositionChoice.Refused(ref, PositionChoice.Limit.RULE, ruleLimit);
        }
        if (counts.task() >= limits.taskLimit()) {
            return new PositionChoice.Refused(ref, PositionChoice.Limit.TASK, limits.taskLimit());
        }
        return new PositionChoice.Chosen(new Position.AtStage(rule.target()), new EntryReason(ref, source));
    }

    private static @Nullable TransitionRule ruleOf(StageDefinition stage, Signal signal, SignalSource source) {
        for (TransitionRule rule : stage.transitionRules()) {
            if (rule.signal().equals(signal)) {
                return rule.sources().contains(source) ? rule : null;
            }
        }
        return null;
    }
}
