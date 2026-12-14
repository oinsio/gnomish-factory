package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * The producer of a decision's scope (FR1, FR9 of add-decision-arbiter; design D8 as amended
 * 2026-12-07): the stage's {@code decisions.scope} is put on the recorded consult beside the author
 * when the consult is issued, so the asking round's committed record — the one input the decision is
 * built from on the live path and on recovery — carries the scope of the stage that asked, for every
 * outcome kind. The section's parsing is {@code PipelineLoaderDecisionsScopeSpec}'s, in {@code
 * :adapters}.
 */
class DecisionTransitionScopeSpec extends DecisionTransitionSpecBase {

    private static DecisionsSection section(DecisionScope scope) {
        new DecisionsSection(new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'opus', [:]), 'rules.md', 3, scope)
    }

    private RecordedConsult committedConsult() {
        (persistence.entries[0].state.attempts()[0].stop() as Stop.DecisionNeeded).consult()
    }

    // Scenario: pipeline/pipeline-config / A stage-scoped arbiter records stage-scoped decisions
    // Scenario: pipeline/pipeline-config / A section without a scope records task-scoped decisions
    def "FR9: a stage whose section names scope #scope records its arbiter's decided consult with that scope and the stage's name"() {
        given: 'a round that asks, an arbiter that decides, then a round that passes'
        executor.scripted << asks() << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])
        arbiter.outcomes << decided()

        when:
        run(pipeline(stage('plan', section(scope))))

        then: 'the committed asking round records the consult with the section scope, beside its author'
        committedConsult().scope() == scope
        committedConsult().author() == 'claude'

        and: 'the decision built from that record is the stage\'s, with the section scope (task 5.1, D7)'
        arbiter.recorded.size() == 1
        (arbiter.recorded[0].decision as Decision).stage() == 'plan'
        (arbiter.recorded[0].decision as Decision).scope() == scope

        where:
        scope << DecisionScope.values()
    }

    // FR9, D8: the scope rides every recorded outcome, not only a decided one — what the report and a
    // recovery read is the record
    def "FR9: a consult that #kind is recorded with the section scope #scope"() {
        given:
        executor.scripted << asks()
        arbiter.outcomes << outcome

        when:
        run(pipeline(stage('plan', section(scope))))

        then:
        committedConsult().scope() == scope

        where:
        kind | outcome | scope
        'cannot decide' | new ConsultOutcome.CannotDecide(UntrustedText.agent('no rule'), CONSULT_USAGE, []) | DecisionScope.TASK
        'cannot decide' | new ConsultOutcome.CannotDecide(UntrustedText.agent('no rule'), CONSULT_USAGE, []) | DecisionScope.STAGE
        'cannot be consulted' | new RuntimeException('box not created') | DecisionScope.TASK
        'cannot be consulted' | new RuntimeException('box not created') | DecisionScope.STAGE
    }
}
