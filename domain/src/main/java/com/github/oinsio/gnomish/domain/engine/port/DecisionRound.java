package com.github.oinsio.gnomish.domain.engine.port;

import com.github.oinsio.gnomish.domain.engine.ConsultOutcome;
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage;
import com.github.oinsio.gnomish.domain.engine.Stop;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;

/**
 * The decision-round port (design D2 of add-decision-arbiter): the engine's one way to consult the
 * arbiter. One {@link #consult} is one {@code decision} request of the executor contract — the
 * gnome's question and option texts, read-only — sent to the executor the stage's {@code
 * decisions.executor} block resolves to in the registry, through that entry's check half and the
 * one runner; its contract result comes back mapped to a {@link ConsultOutcome}. The port is bound
 * at resolution; no arbiter adapter exists beside the runner.
 *
 * <p>A role interface in {@code :domain} because the engine that asks it lives here and {@code
 * :domain} reaches no adapter: the application's round wrapper implements it, specs fake it.
 *
 * <p>Implements FR4 of add-decision-arbiter.
 */
@FunctionalInterface
public interface DecisionRound {

    /** The reason {@link #none()} answers with. */
    String NO_ARBITER = "no arbiter is bound to this run";

    /**
     * The port of a run with no arbiter (a Local Default of this module, {@code
     * process-invariants.md}): every consult is {@link ConsultOutcome.CannotConsult} naming that no
     * arbiter is bound, with no usage, since no executor was asked. The engine consults only a stage
     * that declares a {@code decisions} section, so with this port every existing run keeps its
     * pre-arbiter behavior; a composition root that resolves an arbiter names its own port.
     *
     * @return the port that consults nobody; never null
     */
    static DecisionRound none() {
        return (round, request) ->
                new ConsultOutcome.CannotConsult(UntrustedText.factory(NO_ARBITER), ExecutorUsage.none());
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
}
