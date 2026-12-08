package com.github.oinsio.gnomish.adapter.pipeline

import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.pipeline.ConfigError
import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * A stage's {@code decisions:} section loaded end to end through the real {@link PipelineLoader}
 * (FR1 of add-decision-arbiter): the section's {@code executor:} is the block a stage and a judge
 * check declare, mapped by the one block mapping and judged by the same rules, located at {@code
 * decisions.executor.*}; no arbiter is defaulted; the section has no {@code model} or {@code
 * settings} of its own; and a stage without the section carries none. The decision-rules file's
 * checks are {@code PipelineLoaderDecisionsRulesFileSpec}'s.
 */
class PipelineLoaderDecisionsSpec extends Specification implements DecisionsFixtureSupport {

    @TempDir
    Path root

    Path getRoot() {
        root
    }

    // Scenario: pipeline/pipeline-config / Valid section loads
    def "FR1: a decisions section with an agent block, a rules file inside .gnomish/ and maxDecisions 3 loads onto the stage"() {
        given:
        writeDecisions('''\
  executor:
    type: agent-cli
    model: arbiter-model
    settings:
      maxTurns: 10
  rulesFile: stages/plan/decision-rules.md
  maxDecisions: 3
''')

        when:
        def stage = loaded()

        then:
        stage.decisions() == new DecisionsSection(
                new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'arbiter-model', [maxTurns: 10]),
                'stages/plan/decision-rules.md', 3, DecisionScope.TASK)

        and: 'the same executor type the stage block of the same spelling maps to'
        stage.decisions().executor().type() == stage.executor().type()
    }

    def "FR1: an absent maxDecisions takes the default cap"() {
        given:
        writeDecisions('''\
  executor:
    type: agent-cli
    model: arbiter-model
  rulesFile: stages/plan/decision-rules.md
''')

        expect:
        loaded().decisions().maxDecisions() == DecisionsSection.DEFAULT_MAX_DECISIONS
    }

    def "FR1: a stage without a decisions section carries no arbiter"() {
        given:
        writeValidBaseline()

        expect:
        loaded().decisions() == null
    }

    // Scenario: pipeline/pipeline-config / Arbiter without an executor block is rejected
    def "FR1: a decisions section with no executor block is a located error naming the section's block"() {
        given:
        writeDecisions('  rulesFile: stages/plan/decision-rules.md\n')

        expect:
        loadInvalid() == [
            new ConfigError(MANIFEST, 'decisions.executor',
            "missing required field 'decisions.executor'; a decisions section declares the executor block that decides, as a stage declares its own")
        ]
    }

    // Scenario: pipeline/pipeline-config / Arbiter without an executor block is rejected
    def "FR1: a decisions agent block without a model gets the stage block's missing-model error, at the section"() {
        given:
        writeDecisions('''\
  executor:
    type: agent-cli
  rulesFile: stages/plan/decision-rules.md
''')

        expect:
        loadInvalid() == [
            new ConfigError(MANIFEST, 'decisions.executor.model',
            'missing required executor model; the model must be pinned in the manifest for every agent executor type (api, agent-cli)')
        ]
    }

    // Scenario: pipeline/pipeline-config / Arbiter without an executor block is rejected
    def "FR1: a decisions section declaring #key beside its executor block is refused as an unknown field of the section"() {
        given:
        writeDecisions('''\
  executor:
    type: agent-cli
    model: m
  rulesFile: stages/plan/decision-rules.md
''' + line)

        expect:
        loadInvalid() == [
            new ConfigError(MANIFEST, "decisions.${key}".toString(), "unknown field '${key}'".toString())
        ]

        where:
        key | line
        'model' | '  model: m\n'
        'settings' | '  settings:\n    maxTurns: 3\n'
    }

    def "FR1: a decisions block's type is checked by the block's shape check: an unknown type is located at the section"() {
        given: 'an unknown type, which maps on as a stage block of an unknown type does, so the domain rules see it too'
        writeDecisions('''\
  executor:
    type: oracle
  rulesFile: stages/plan/decision-rules.md
''')

        expect:
        loadInvalid() == [
            new ConfigError(MANIFEST, 'decisions.executor.type',
            "unknown executor 'oracle'; known executors are api, agent-cli, program, command"),
            new ConfigError(MANIFEST, 'decisions.executor.model',
            'missing required executor model; the model must be pinned in the manifest for every agent executor type (api, agent-cli)'),
            new ConfigError(MANIFEST, 'decisions.executor.type',
            "executor type 'api' resolves to no executor; a decisions section needs an executor that serves role 'decision' (type agent-cli, or a program whose describe lists 'decision')")
        ]
    }

    def "FR1: a non-positive maxDecisions is a located error"() {
        given:
        writeDecisions('''\
  executor:
    type: agent-cli
    model: m
  rulesFile: stages/plan/decision-rules.md
  maxDecisions: 0
''')

        expect:
        loadInvalid() == [
            new ConfigError(MANIFEST, 'decisions.maxDecisions',
            "non-positive maxDecisions 0; the cap on a stage's consults must be at least 1")
        ]
    }

    def "FR1: a decisions command block is refused for the decision role it does not serve"() {
        given:
        writeDecisions('''\
  executor:
    type: command
    command: ./decide.sh
  rulesFile: stages/plan/decision-rules.md
''')

        expect:
        loadInvalid() == [
            new ConfigError(MANIFEST, 'decisions.executor.type',
            "executor type 'command' resolves to the built-in executor 'command', which serves only role 'transform'"
            + "; a decisions section needs an executor that serves role 'decision' (type agent-cli, or a program whose describe lists 'decision')")
        ]
    }
}
