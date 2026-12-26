package com.github.oinsio.gnomish.domain.pipeline

import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import spock.lang.Specification

/**
 * PipelineStages.all is the set every per-stage check walks: the main line in pipeline order,
 * then the side stages in side order, since a side stage is a stage held to the same rules.
 * Implements FR2 of add-signal-transitions.
 */
class PipelineStagesSpec extends Specification {

    private static StageDefinition stage(String name) {
        new StageDefinition(
                name, "Purpose of $name", [], [],
                new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model', [:]),
                "stages/$name/instructions.md",
                [VerifyChecks.command('true')],
                new AutonomyLimits(3), AdvancementMode.AUTO)
    }

    private static PipelineDefinition model(List<String> mainLine, List<String> side) {
        new PipelineDefinition(
                SchemaVersionRule.SUPPORTED_VERSION, new AutonomyLimits(3),
                mainLine.collect {
                    stage(it)
                }, null, [], [], side.collect {
                    stage(it)
                })
    }

    def "FR2: every stage is the main line in order, then the side stages in order"() {
        expect:
        PipelineStages.all(model(['plan', 'review'], ['z-fix', 'a-fix']))*.name() == [
            'plan',
            'review',
            'z-fix',
            'a-fix'
        ]
    }

    def "FR2: a pipeline with no side list yields its main line"() {
        expect:
        PipelineStages.all(model(['plan'], []))*.name() == ['plan']
    }

    def "the returned list is immutable"() {
        when:
        PipelineStages.all(model(['plan'], ['fix'])).add(stage('x'))

        then:
        thrown(UnsupportedOperationException)
    }
}
