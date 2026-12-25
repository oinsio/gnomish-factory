package com.github.oinsio.gnomish.domain.engine.fake

import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.PendingPollRecord
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition

/**
 * The start state of a new task at a named stage, for a spec whose subject is not the pipeline: the
 * state {@link TaskState#atStart(PipelineDefinition, String)} builds, asked of a one-stage pipeline
 * declaring {@code stage}, so the fixture takes its start position from {@code Advancement} like
 * every production start (design D5 of model-task-run-aggregate) and never spells a position itself.
 *
 * <p>It is also the one owner of a state a spec needs in the task's first visit with given counters,
 * rounds and usage ({@link #inFirstVisit}): a spec never builds a state without a visit, since no
 * such state exists (design D3; FR4, G6 of model-task-run-aggregate), and never spells the visit
 * itself unless the visit is its subject.
 *
 * <p>Test fixture, not production code.
 */
final class StartStates {

    private static final AutonomyLimits LIMITS = new AutonomyLimits(1)

    /** The stage of the pipeline whose start opens the first visit {@link #inFirstVisit} takes. */
    private static final String FIRST_STAGE = 'start'

    private StartStates() {}

    /** The start state at {@code stage}: nothing burned or recorded, in visit 1, opened by the start. */
    static TaskState at(String stage) {
        TaskState.atStart(declaring(stage), stage)
    }

    /**
     * A state at {@code position} in the task's first visit, the one {@link TaskState#atStart} opens,
     * with the given counters, rounds, usage, version pin, pending polls and consult count. Each round
     * that names no visit yet is stamped with the first visit's number, as the state's round writers
     * stamp a round they record, so every round given is a round of the current visit; a round that
     * already names a visit keeps it. The state is built from its parts, not through the transitions,
     * because a spec's totals and counters are its own and the usage fold refuses a round with no
     * participant entry.
     */
    static TaskState inFirstVisit(Position position, int attemptsUsed, List<AttemptRecord> rounds,
            UsageSnapshot totals, ExecutorVersions versions, List<PendingPollRecord> polls = [], int consults = 0) {
        def visit = TaskState.atStart(declaring(FIRST_STAGE)).visit()
        def stamped = rounds.collect {
            it.visit() == 0 ? it.inVisit(visit.number()) : it
        }
        new TaskState(position, visit, attemptsUsed, stamped, totals, versions, polls, consults)
    }

    /** A one-stage pipeline declaring {@code stage}, for a reader that takes the start from a definition. */
    static PipelineDefinition declaring(String stage) {
        new PipelineDefinition('1', LIMITS, [
            new StageDefinition(stage, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
            'instructions.md', [], LIMITS, AdvancementMode.AUTO)
        ])
    }
}
