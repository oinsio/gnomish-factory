package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.TransitionLimits
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * A run at {@code implement}, whose rule {@code plan-invalid} lets the arbiter return the task to
 * {@code plan}, for the specs of an arbiter's choice of the law's option (rows 17 and 18 of
 * add-signal-transitions' state table; design D7, D8).
 */
abstract class ArbiterLawOptionSpecBase extends DecisionTransitionSpecBase {

    static final String OPTION = 'The plan is wrong: return it for revision'
    static final Signal PLAN_INVALID = new Signal('plan-invalid')
    static final RuleRef RULE = new RuleRef('implement', PLAN_INVALID)
    static final ConsultOption.Law LAW_OPTION = new ConsultOption.Law(UntrustedText.manifest(OPTION), PLAN_INVALID)
    static final PipelineDefinition LAW = law()

    /** The pipeline {@code plan}, {@code implement} with {@code implement}'s rule for {@code sources}, under {@code limit}. */
    static PipelineDefinition law(Integer limit = null, Set<SignalSource> sources = [SignalSource.ARBITER], DecisionsSection decisions = DECISIONS) {
        law([
            new TransitionRule(PLAN_INVALID, 'plan', sources, limit == null ? OptionalInt.empty() : OptionalInt.of(limit), SignalSource.ARBITER in sources ? Optional.of(OPTION) : Optional.empty())
        ], decisions)
    }

    static PipelineDefinition law(List<TransitionRule> rules, DecisionsSection decisions = DECISIONS) {
        def plain = stage('implement', decisions)
        def implement = new StageDefinition(plain.name(), plain.purpose(), plain.inputs(), plain.outputs(), plain.executor(),
                plain.instructionsRef(), plain.verify(), plain.limits(), plain.advancement(), plain.allowsProtected(), decisions, rules, Optional.empty())
        new PipelineDefinition('1', plain.limits(), [
            stage('plan', decisions),
            implement
        ], null, [], [], [], TransitionLimits.DEFAULTS)
    }

    static ConsultOutcome.Decided choosing(ConsultOption option) {
        new ConsultOutcome.Decided(option, UntrustedText.agent('rule 1'), CONSULT_USAGE, [])
    }

    /** The task at {@code implement} after {@code taken} firings of the rule since the last human act. */
    static TaskState atImplement(int taken) {
        def visits = (0..<taken).collect { signalled(2 + 2 * it, it + 1) }
        new TaskState(new Position.AtStage('implement'), new StageVisit(2 + 2 * taken + 1, VisitOpening.ADVANCED), 0, [],
        UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0, TransitionCounts.recorded(visits, taken))
    }

    static StageVisit signalled(int number, int decision = 1) {
        new StageVisit(number, VisitOpening.SIGNALLED, Optional.of(new EntryReason(RULE, SignalSource.ARBITER)), OptionalInt.of(decision))
    }

    void passes(int rounds) {
        rounds.times {
            executor.scripted << completed()
            builtinRunner.scripted << new Verdict.Pass(null, [])
        }
    }

    /**
     * The state a run leaves that asked at {@code implement}, was answered with {@code chosen} and
     * died before the decision commit; the script is left empty.
     */
    TaskState killedBeforeDecision(PipelineDefinition definition, TaskState from, ConsultOption chosen = LAW_OPTION) {
        def killing = new ScriptedArbiter(persistence) {
                    @Override
                    TaskRun record(String taskId, Decision decision, PipelineDefinition ignored) {
                        throw new DecisionTransitionSpecBase.Kill()
                    }
                }
        killing.outcomes << choosing(chosen)
        executor.scripted << asks()
        try {
            new Engine().run(definition, CONTEXT, from, WORKSPACE, portsWith(killing))
            assert false: 'the live run was not killed at the decision append'
        } catch (DecisionTransitionSpecBase.Kill ignored) {
            // the kill: the asking round is committed, the decision is not
        }
        persistence.entries.last().state
    }

    /** Forgets what the live run did, so a pickup's own work is all there is to see. */
    void forget() {
        executor.requests.clear()
        listener.events.clear()
        arbiter.consults.clear()
        arbiter.recorded.clear()
    }

    List<EngineEvent.TransitionTaken> taken() {
        listener.events.findAll { it instanceof EngineEvent.TransitionTaken }
    }

    List<EngineEvent.TransitionRefused> refused() {
        listener.events.findAll { it instanceof EngineEvent.TransitionRefused }
    }

    static EscalationReport.TransitionStopped stopped(TaskOutcome outcome) {
        assert outcome instanceof TaskOutcome.Escalated
        assert outcome.report() instanceof EscalationReport.TransitionStopped
        outcome.report() as EscalationReport.TransitionStopped
    }
}
