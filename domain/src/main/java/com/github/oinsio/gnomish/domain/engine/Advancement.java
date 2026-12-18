package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;

/**
 * The one chooser of a position in a pipeline (FR8): where a task starts ({@link #start}), the
 * stage that follows the current one in the pipeline's declared order, and the {@link Position} a
 * pass of that stage leaves the task at. Kept out of {@link Engine} so the driver loop stays small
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
 * <p>Implements FR8 of add-stage-engine; FR1, FR3 of make-checkpoint-gate-durable; FR8 of
 * model-task-run-aggregate.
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
     * {@code AUTO} stage leaves it at the following stage, or at the explicit {@link
     * Position.PipelineEnd} past the last one ({@link #afterGate}). The pass transition, {@link
     * TaskState#recordPassAndAdvance}, asks this to decide what a passing round's own commit records
     * (FR4 of harden-task-branch-contract; D6 of model-task-run-aggregate); no other caller does.
     *
     * @param definition the pipeline whose declared order is walked; never null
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
     * The position that follows {@code stage} in the pipeline's declared order: {@link
     * Position.AtStage} the next stage, or the explicit {@link Position.PipelineEnd} when {@code
     * stage} is last (FR8). This is the {@code AUTO} branch of {@link #positionAfter} and the
     * position an approved gate moves to; the approval reaches it only through {@link
     * TaskState#approved} (design D2, D7 of make-checkpoint-gate-durable). The stage's own
     * advancement mode does not enter here — that decision is {@link #positionAfter}'s. Matches by
     * name, so it resolves against the pipeline the run is driving even if {@code stage} is a
     * different instance; a stage the pipeline does not declare has nothing after it.
     *
     * @param definition the pipeline whose declared order is walked; never null
     * @param stage the stage the task moves past; never null
     * @return the following position; never null and never a gate
     */
    static Position afterGate(PipelineDefinition definition, StageDefinition stage) {
        var stages = definition.stages();
        for (int i = 0; i + 1 < stages.size(); i++) {
            if (stages.get(i).name().equals(stage.name())) {
                return new Position.AtStage(stages.get(i + 1).name());
            }
        }
        return new Position.PipelineEnd();
    }
}
