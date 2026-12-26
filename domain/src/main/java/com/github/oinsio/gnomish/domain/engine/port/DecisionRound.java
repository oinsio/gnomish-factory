package com.github.oinsio.gnomish.domain.engine.port;

import com.github.oinsio.gnomish.domain.engine.ConsultOutcome;
import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.Stop;
import com.github.oinsio.gnomish.domain.engine.TaskRun;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;

/**
 * The decision-round port (design D2 of add-decision-arbiter): the engine's one way to consult the
 * arbiter, and to make a decided consult durable. One {@link #consult} is one {@code decision} request
 * of the executor contract — the gnome's question and option texts, read-only — sent to the executor
 * the stage's {@code decisions.executor} block resolves to in the registry, through that entry's check
 * half and the one runner; its contract result comes back mapped to a {@link ConsultOutcome}. One
 * {@link #record} lands a decided consult's {@link Decision} through the task's one decision append,
 * as a human decision's (D7, D12), and answers with the task run it applied (design D17, D23 of
 * model-task-run-aggregate). The port is bound
 * at resolution; no arbiter adapter exists beside the runner, and no second decision writer.
 *
 * <p>A role interface in {@code :domain} because the engine that asks it lives here and {@code
 * :domain} reaches no adapter: the application's round wrapper implements it, specs fake it.
 *
 * <p>Implements FR4, FR5 of add-decision-arbiter; FR14 of model-task-run-aggregate.
 */
public interface DecisionRound {

    /** The reason {@link #none()} answers with. */
    String NO_ARBITER = "no arbiter is bound to this run";

    /**
     * The port of a run with no arbiter (a Local Default of this module, {@code
     * process-invariants.md}): every consult is {@link ConsultOutcome.CannotConsult} naming that no
     * arbiter is bound, with no usage, since no executor was asked; and since it never decides, a
     * {@link #record} on it is a wiring fault and refuses. The engine consults only a stage that
     * declares a {@code decisions} section, so with this port every existing run keeps its
     * pre-arbiter behavior; a composition root that resolves an arbiter names its own port.
     *
     * @return the port that consults nobody; never null
     */
    static DecisionRound none() {
        return NoArbiter.INSTANCE;
    }

    /**
     * Consults the arbiter of {@code round}'s stage on {@code request}, once.
     *
     * @param round the round that stopped on the request: the task context, the stage — whose {@link
     *     com.github.oinsio.gnomish.domain.pipeline.StageDefinition#decisions()} names the arbiter —
     *     the working copy and the attempt; never null
     * @param request the valid decision request the round stopped on: the question and at least two
     *     option texts (D6); never null
     * @return the consult's mapped outcome; never null — an infrastructure failure is {@link
     *     ConsultOutcome.CannotConsult}, never a throw for a failure the executor reported
     */
    ConsultOutcome consult(StageExecutor.Request round, Stop.DecisionNeeded request);

    /**
     * Applies a decided consult's {@code decision} for {@code taskId} as the event "arbiter decided"
     * through the lifecycle port of the run's medium, and answers with the task run that write
     * applied (design D17, D23 of model-task-run-aggregate): the decision in its context, the state in
     * a visit opened by the decision with the attempt counter reset. On a task branch that is the
     * task's one decision append, the write a human decision lands through (D7, D12 of
     * add-decision-arbiter); a run with no task branch applies it to the task run it keeps in memory,
     * by the same rule. Called only after the round that asked was committed, and before any round
     * consumes the decision (NFR-R1). An implementation that cannot apply the event throws; the
     * engine then ends the run as aborted rather than continue on a decision no medium records.
     *
     * @param taskId the task the decision belongs to; never blank
     * @param decision the decision the consult made, built by the one decision builder; never null
     * @param definition the pipeline the run drives, whose rule a decision's signal follows (design
     *     D7 of add-signal-transitions); never null
     * @return the task run the write applied, which the answered stage continues from; never null
     */
    TaskRun record(String taskId, Decision decision, PipelineDefinition definition);
}
