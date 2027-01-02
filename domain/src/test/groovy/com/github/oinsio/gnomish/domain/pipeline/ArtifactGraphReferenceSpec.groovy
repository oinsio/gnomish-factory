package com.github.oinsio.gnomish.domain.pipeline

import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks

import spock.lang.Specification

/**
 * ArtifactGraphRule, reference-resolution contract (design D4 of add-signal-transitions): the
 * artifact graph is validated against the law's transition graph carried by PipelineDefinition
 * (main line, side stages, rules, exits), never used to derive it. An Internal input must name an
 * output id some stage produces (else dangling) other than the consumer alone (else
 * self-reference), and a required one must be produced on every path from the start to its stage
 * (else a path error naming the path, see ArtifactGraphPathSpec); an optional one needs no
 * producer on any path; Source inputs need no producer. Errors are located ConfigErrors naming the
 * consuming stage's manifest (NFR-O1, UX2). Under duplicate ids the walk stays deterministic: a
 * reference resolves when any producer of the id lies on every path, while the duplicate error (see
 * ArtifactGraphDuplicateIdSpec) fires separately. Error order is deterministic (NFR-R1): duplicate
 * errors first in first-declaration order, then reference errors in stage order (main line, then
 * side), then input declaration order.
 * Implements FR4, the earlier-stage clause of FR6 and the DAG-consistency clause of FR3 of
 * load-pipeline-config; FR4 of add-signal-transitions.
 */
class ArtifactGraphReferenceSpec extends Specification {

    private static StageDefinition stage(String name, List<ArtifactInput> inputs, List<String> outputIds) {
        new StageDefinition(
                name, "Purpose of $name",
                inputs, outputIds.collect { new ArtifactOutput(it) },
                new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'claude-sonnet-4-5', [:]),
                "stages/$name/instructions.md",
                [
                    VerifyChecks.command('./gradlew check')
                ],
                new AutonomyLimits(3), AdvancementMode.AUTO)
    }

    private static List<ConfigError> validate(List<StageDefinition> mainLine) {
        ArtifactGraphRule.validate(new PipelineDefinition(
                        SchemaVersionRule.SUPPORTED_VERSION, new AutonomyLimits(3), mainLine, null, []))
    }

    private static ArtifactInput internal(String id) {
        new ArtifactInput.Internal(id)
    }

    private static ArtifactInput optional(String id) {
        new ArtifactInput.Internal(id, true)
    }

    private static ArtifactInput source() {
        new ArtifactInput.Source()
    }

    private static ConfigError duplicate(String id, List<String> declaringStages) {
        String stageNames = declaringStages.collect { "'$it'" }.join(', ')
        new ConfigError("stages/${declaringStages.first()}/stage.yaml", "outputs[$id]",
                "duplicate output id '$id' declared ${declaringStages.size()} times by stages " +
                "$stageNames; output ids must be unique across the pipeline" as String)
    }

    private static ConfigError dangling(String consumer, String id) {
        new ConfigError("stages/$consumer/stage.yaml", "inputs[$id]",
                "internal input references output id '$id', which no stage produces" as String)
    }

    private static ConfigError selfReference(String consumer, String id) {
        new ConfigError("stages/$consumer/stage.yaml", "inputs[$id]",
                "internal input references output id '$id', which is produced by stage '$consumer' itself; " +
                'the producer must be another stage' as String)
    }

    private static ConfigError noProducerOnPath(String consumer, String id, String path, String producers) {
        new ConfigError("stages/$consumer/stage.yaml", "inputs[$id]",
                "required internal input '$id' of stage '$consumer' has no producer on the path $path: " +
                "only $producers produces it; mark the input 'optional: true', or declare a producer of " +
                "'$id' on that path" as String)
    }

    // FR4 delta-spec scenarios: internal inputs resolving to earlier outputs
    // and source inputs needing no producer are exactly what a consistent
    // artifact graph looks like — no errors
    // Scenario: pipeline/pipeline-config / Internal input resolves to an earlier output
    // Scenario: pipeline/pipeline-config / Source input needs no producer
    def "a consistent artifact graph (#label) produces no errors"() {
        expect: 'validating the stages yields an empty error list'
        validate(stages) == []

        where:
        label | stages
        'multi-stage chain of internal + source' | [
            stage('plan', [source()], ['plan-doc']),
            stage('implement', [
                internal('plan-doc'),
                source()
            ], ['code']),
            stage('review', [
                internal('code'),
                internal('plan-doc')
            ], ['review-report']),
        ]
        'a single stage with only source inputs' | [
            stage('gather', [source(), source()], ['notes'])
        ]
    }

    // FR4/FR6 delta-spec scenario: a dangling reference (kept, same error) or
    // a forward one (a required input whose only producer is later: no
    // producer on the main-line path to it, naming the late producer) is a
    // located error identifying the input and the missing/late producer; a
    // same-stage reference is a self-reference (kept)
    // Scenario: pipeline/pipeline-config / Dangling or forward reference is rejected
    def "a #label reference is a located error identifying the input and producer"() {
        expect: 'exactly the classified reference error'
        validate(stages) == expected

        where:
        label | stages || expected
        'dangling' | [
            stage('implement', [internal('ghost')], ['code'])
        ] || [
            dangling('implement', 'ghost')
        ]
        'dangling optional' | [
            stage('implement', [optional('ghost')], ['code'])
        ] || [
            dangling('implement', 'ghost')
        ]
        'self' | [
            stage('plan', [internal('plan-doc')], ['plan-doc'])
        ] || [
            selfReference('plan', 'plan-doc')
        ]
        'self optional' | [
            stage('plan', [optional('plan-doc')], ['plan-doc'])
        ] || [
            selfReference('plan', 'plan-doc')
        ]
        'forward' | [
            stage('scope', [source()], ['scope-doc']),
            stage('implement', [internal('plan-doc')], ['code']),
            stage('plan', [source()], ['plan-doc']),
        ] || [
            noProducerOnPath('implement', 'plan-doc', "'scope' -> 'implement'", "stage 'plan'")
        ]
    }

    // FR4/FR6 interplay contract: with duplicate ids the walk stays
    // deterministic — a reference resolves when a producer lies on every path
    // (only the duplicate error fires); otherwise the path error names every
    // producer in declaration order; the self-reference is the consumer as the
    // id's only producer
    def "with duplicate ids (#label) reference resolution stays deterministic"() {
        expect: 'the duplicate error, plus only genuinely unresolved references'
        validate(stages) == expected

        where:
        label | stages || expected
        'any earlier duplicate resolves' | [
            stage('plan', [source()], ['api']),
            stage('design', [source()], ['api']),
            stage('implement', [internal('api')], ['code']),
        ] || [
            duplicate('api', ['plan', 'design'])
        ]
        'the path error names every late producer' | [
            stage('implement', [internal('api')], ['code']),
            stage('plan', [source()], ['api']),
            stage('design', [source()], ['api']),
        ] || [
            duplicate('api', ['plan', 'design']),
            noProducerOnPath('implement', 'api', "'implement'", "stages 'plan', 'design'")
        ]
        'a consumer that is one of two producers is no self-reference' | [
            stage('plan', [internal('api')], ['api']),
            stage('design', [source()], ['api']),
        ] || [
            duplicate('api', ['plan', 'design']),
            noProducerOnPath('plan', 'api', "'plan'", "stages 'plan', 'design'")
        ]
        'a consumer declaring the id twice is a self-reference' | [
            stage('plan', [internal('api')], ['api', 'api']),
        ] || [
            duplicate('api', ['plan', 'plan']),
            selfReference('plan', 'api')
        ]
    }

    // NFR-R1 determinism: duplicate errors first (first-declaration order),
    // then reference errors in pipeline order, then input declaration order —
    // and a source input between bad ones contributes nothing
    def "errors are ordered by rule, pipeline order, then input order"() {
        given: 'a pipeline with a duplicated id and dangling refs across stages'
        def stages = [
            stage('plan', [internal('missing-a')], ['dup']),
            stage('implement', [
                internal('z-ghost'),
                source(),
                internal('a-ghost'),
                internal('dup')
            ], ['dup', 'code']),
        ]

        expect: 'duplicates first, then references in declaration order; the dup reference resolves'
        validate(stages) == [
            duplicate('dup', ['plan', 'implement']),
            dangling('plan', 'missing-a'),
            dangling('implement', 'z-ghost'),
            dangling('implement', 'a-ghost'),
        ]
    }
}
