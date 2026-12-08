package com.github.oinsio.gnomish.domain.pipeline

import com.github.oinsio.gnomish.domain.engine.DecisionScope
import spock.lang.Specification

/**
 * FR1 of add-decision-arbiter: a stage's {@code decisions:} section is judged through the pure
 * validator by the rules a stage's and a judge check's executor block are judged by — the mechanism
 * rule, the role rule (here for role {@code decision}) and the reference rule — located at {@code
 * decisions.executor.*}, and its cap must be positive. A stage without the section is untouched.
 */
class DecisionsSectionRuleSpec extends Specification {

    private static final String MANIFEST = 'stages/plan/stage.yaml'

    private static StageDefinition stage(DecisionsSection decisions) {
        new StageDefinition('plan', 'Purpose of plan', [new ArtifactInput.Source()], [],
        new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'm', [:]),
        'stages/plan/instructions.md', [], new AutonomyLimits(2), AdvancementMode.AUTO, false, decisions)
    }

    private static DecisionsSection section(StageDefinition.Executor block, int cap = 3) {
        new DecisionsSection(block, 'decision-rules.md', cap, DecisionScope.TASK)
    }

    private static StageDefinition.Executor block(ExecutorType type, String model, String name = null, String command = null) {
        new StageDefinition.Executor(type, model, [:], Sandbox.none(), name, command == null ? null : new CommandLine(command))
    }

    private static List<ConfigError> validate(StageDefinition stage) {
        PipelineValidator.validate(new PipelineDefinition('1', new AutonomyLimits(2), [stage], null,
        [
            new ExecutorDeclaration('acme', ExecutorDeclaration.Type.PROGRAM, ['acme'], [:], [], [])
        ]))
    }

    // Scenario: pipeline/pipeline-config / Valid section loads
    def "FR1: a stage with a sound decisions section, or none, yields no error"() {
        expect:
        validate(stage(decisions)) == []

        where:
        decisions << [
            null,
            section(block(ExecutorType.AGENT_CLI, 'arbiter-model')),
            section(block(ExecutorType.PROGRAM, '', 'acme'), 1)
        ]
    }

    // Scenario: pipeline/pipeline-config / Arbiter without an executor block is rejected
    def "FR1: an agent decisions block with no model gets the stage block's missing-model error, at decisions.executor"() {
        expect:
        validate(stage(section(block(ExecutorType.AGENT_CLI, '')))) == [
            new ConfigError(MANIFEST, 'decisions.executor.model',
            'missing required executor model; the model must be pinned in the manifest for every agent executor type (api, agent-cli)')
        ]
    }

    def "FR1: a decisions block whose type resolves to no decision executor is a located error naming the role: #label"() {
        expect:
        validate(stage(section(decisionsBlock))) == [
            new ConfigError(MANIFEST, 'decisions.executor.type', reason
            + "; a decisions section needs an executor that serves role 'decision' (type agent-cli, or a program whose describe lists 'decision')")
        ]

        where:
        label | decisionsBlock || reason
        'command' | block(ExecutorType.COMMAND, '', null, 'decide.sh') || "executor type 'command' resolves to the built-in executor 'command', which serves only role 'transform'"
        'api' | block(ExecutorType.API, 'm') || "executor type 'api' resolves to no executor"
    }

    def "FR1: a decisions block's reference is judged as a stage's: #label"() {
        expect:
        validate(stage(section(decisionsBlock))) == expected

        where:
        label | decisionsBlock || expected
        'a program naming nothing' | block(ExecutorType.PROGRAM, '') || [
            new ConfigError(MANIFEST, 'decisions.executor.name',
            "missing required field 'decisions.executor.name'; a program decisions section names the executor declaration it runs")
        ]
        'a program naming an undeclared executor' | block(ExecutorType.PROGRAM, '', 'ghost') || [
            new ConfigError(MANIFEST, 'decisions.executor.name', "unknown executor 'ghost'; declared executors are acme")
        ]
        'an agent block naming a declared executor' | block(ExecutorType.AGENT_CLI, 'm', 'acme') || [
            new ConfigError(MANIFEST, 'decisions.executor.name',
            "executor 'acme' is a declared executor, which only a program decisions section runs; declare executor.type program or drop executor.name")
        ]
    }

    def "FR1: a non-positive maxDecisions #cap is a located error"() {
        expect:
        validate(stage(section(block(ExecutorType.AGENT_CLI, 'm'), cap))) == [
            new ConfigError(MANIFEST, 'decisions.maxDecisions',
            "non-positive maxDecisions $cap; the cap on a stage's consults must be at least 1".toString())
        ]

        where:
        cap << [0, -1]
    }
}
