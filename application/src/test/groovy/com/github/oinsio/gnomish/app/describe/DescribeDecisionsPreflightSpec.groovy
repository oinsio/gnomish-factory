package com.github.oinsio.gnomish.app.describe

import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.ArtifactInput
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ConfigError
import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.Sandbox
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition

/**
 * The describe preflight's decisions use site (FR1 of add-decision-arbiter): a {@code decisions:}
 * section's {@code program} block names the law's executor that decides, which must serve role
 * {@code decision}, and the block's settings are held to that executor's schema exactly as a stage
 * block naming it is — located under the section's {@code decisions.executor}.
 */
class DescribeDecisionsPreflightSpec extends DescribePreflightSpecBase {

    // Scenario: pipeline/pipeline-config / An arbiter executor without the decision role is rejected
    def "FR1: a decisions block naming a program whose describe lists no decision role is a located error naming the stage, decisions, the executor and the role"() {
        when:
        def outcome = preflight().describe(environment, law(['acme': describeAs('verdict-only')],
        arbitrated(block(ExecutorType.PROGRAM, 'acme'))))

        then:
        outcome == new DescribeOutcome.Invalid([
            new ConfigError('stages/build/stage.yaml', 'decisions.executor.name',
            "executor 'acme' does not serve role 'decision', which the decisions section of stage 'build' needs; its describe lists verdict")
        ])
    }

    // FR1: a program serving decision passes; an agent-cli block, and a block naming no described
    //     executor, are not this use site's to judge
    def "FR1: #label passes the decisions use site"() {
        expect:
        preflight().describe(environment, law(['acme': describeAs('reference')], arbitrated(decisionsBlock)))
        instanceof DescribeOutcome.Described

        where:
        label | decisionsBlock
        'a program block whose executor serves decision' | block(ExecutorType.PROGRAM, 'acme')
        'an agent-cli block' | block(ExecutorType.AGENT_CLI, null)
        'a block naming an undescribed executor' | block(ExecutorType.PROGRAM, 'other')
    }

    // FR1: the decisions block's settings are held to the executor's schema, located at the block
    def "FR1: a decisions block's settings breaking its executor's schema are located at the block"() {
        when:
        def outcome = preflight().describe(environment, law(['acme': describeAs('reference')],
        arbitrated(new StageDefinition.Executor(ExecutorType.PROGRAM, '', [defer: 'yes'], Sandbox.none(), 'acme'))))

        then:
        ((DescribeOutcome.Invalid) outcome).errors()*.where() == [
            'decisions.executor.settings.defer'
        ]
    }

    private static StageDefinition.Executor block(ExecutorType type, String name) {
        new StageDefinition.Executor(type, type == ExecutorType.AGENT_CLI ? 'm' : '', [:], Sandbox.none(), name)
    }

    /** A stage {@code build} run by an agent CLI whose decisions section declares {@code block}. */
    private static StageDefinition arbitrated(StageDefinition.Executor block) {
        new StageDefinition('build', 'Purpose of build', [new ArtifactInput.Source()], [],
        new StageDefinition.Executor(ExecutorType.AGENT_CLI, '', [:], Sandbox.none(), null),
        'stages/build/instructions.md', [], new AutonomyLimits(2), AdvancementMode.AUTO, false,
        new DecisionsSection(block, 'stages/build/decision-rules.md', 3, DecisionScope.TASK))
    }
}
