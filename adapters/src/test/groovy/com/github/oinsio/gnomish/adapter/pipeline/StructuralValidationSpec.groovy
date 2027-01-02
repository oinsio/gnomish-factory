package com.github.oinsio.gnomish.adapter.pipeline

import com.github.oinsio.gnomish.domain.pipeline.ConfigError
import spock.lang.Specification

/**
 * StructuralValidation checks the shape of an already-parsed DTO: the required
 * fields the mapper (task 5.3) needs, and the raw-string enums Jackson accepts
 * verbatim (executor type, advancement). Missing required fields deserialize to
 * null because every wire field is nullable (D2); an unknown enum value is a
 * raw string. Both become located ConfigErrors here (FR5), so the mapper only
 * ever sees a structurally acceptable DTO.
 *
 * Boundary (5.2 vs later tasks): fields a pure domain rule already owns are NOT
 * re-checked to avoid double-reporting — config.yaml schemaVersion presence is
 * SchemaVersionRule (4.1); an empty pipeline stage list is StageOrderRule (4.2);
 * a blank executor/judge model is StageSanityRule (4.4); external/judge value
 * ranges are StageSanityRule (4.4). Structural validation catches only shape
 * problems no domain rule can (a null where the mapper needs a value, an unknown
 * discriminator/enum).
 * Implements FR5 of load-pipeline-config.
 */
class StructuralValidationSpec extends Specification {

    // --- pipeline.yaml -----------------------------------------------------

    def "pipeline.yaml with a stages list is structurally clean; an absent stages key is a structural error"() {
        expect: 'a present list (even empty — emptiness is a domain rule) is clean'
        StructuralValidation.checkPipeline(new PipelineDto(['plan'])).isEmpty()
        StructuralValidation.checkPipeline(new PipelineDto([])).isEmpty()

        and: 'an absent stages key (null) is a structural shape error'
        def errors = StructuralValidation.checkPipeline(new PipelineDto(null))
        errors.size() == 1
        with(errors[0] as ConfigError) {
            file() == 'pipeline.yaml'
            where() == 'stages'
            message() == "missing required field 'stages'"
        }
    }

    // FR2 of add-signal-transitions: a side list of names the main line does not hold is clean
    def "pipeline.yaml with a side list apart from the main line is structurally clean"() {
        expect:
        StructuralValidation.checkPipeline(new PipelineDto(['plan', 'review'], ['revise-plan'])).isEmpty()
        StructuralValidation.checkPipeline(new PipelineDto(['plan'], [])).isEmpty()
    }

    // Scenario: pipeline/pipeline-config / A name in both lists is rejected
    def "FR2 of add-signal-transitions: a name under both stages and side is a located error naming the stage and both lists"() {
        when:
        def errors = StructuralValidation.checkPipeline(new PipelineDto(['plan', 'review'], ['review']))

        then:
        errors == [
            new ConfigError('pipeline.yaml', 'side[review]',
            "stage 'review' is listed under both 'stages' and 'side'; list it under one of them")
        ]
    }

    // Scenario: pipeline/pipeline-config / Empty or duplicate order is rejected
    def "FR2 of add-signal-transitions: a name repeated under side is one located error"() {
        when:
        def errors = StructuralValidation.checkPipeline(
                new PipelineDto(['plan'], [
                    'revise-plan',
                    'archive',
                    'revise-plan',
                    'revise-plan'
                ]))

        then:
        errors == [
            new ConfigError('pipeline.yaml', 'side[revise-plan]',
            "duplicate side stage name 'revise-plan' declared 3 times; stage names must be unique")
        ]
    }

    // FR2 of add-signal-transitions: an absent stages key leaves the side list to be judged alone
    def "a side list is judged even when the stages key is absent"() {
        expect:
        StructuralValidation.checkPipeline(new PipelineDto(null, ['a', 'a']))*.where() == ['stages', 'side[a]']
    }

    // --- stage.yaml: a fully-populated stage is clean ----------------------

    def "a fully-populated stage.yaml is structurally clean"() {
        given: 'a stage with every required field present and known enums'
        def stage = new StageDto(
                'purpose',
                [
                    new ArtifactInputDto.Source(),
                    new ArtifactInputDto.Internal('plan-doc')
                ] as List<ArtifactInputDto>,
                [
                    new ArtifactOutputDto('impl-diff')
                ],
                new ExecutorDto('agent-cli', 'model', null),
                'stages/build/instructions.md',
                [
                    new VerifyCheckDto.Command('true', null)
                ],
                null,
                'auto')

        expect:
        StructuralValidation.checkStage('stages/build/stage.yaml', stage).isEmpty()
    }

    // --- stage.yaml: each missing required field / unknown enum ------------

    // Scenario: pipeline/pipeline-config / Missing required field is reported
    // Scenario: pipeline/pipeline-config / Unknown enum value is reported
    def "each structural stage problem yields its exact located error"() {
        when:
        def errors = StructuralValidation.checkStage('stages/build/stage.yaml', stage)

        then:
        errors.size() == 1
        with(errors[0] as ConfigError) {
            file() == 'stages/build/stage.yaml'
            where() == expectedWhere
            message() == expectedMessage
        }

        where:
        scenario | stage || expectedWhere | expectedMessage
        'missing purpose' | stageWith(purpose: null) || 'purpose' | "missing required field 'purpose'"
        'missing executor block' | stageWith(executor: null) || 'executor' | "missing required field 'executor'"
        'missing executor type' | stageWith(executor: exec(type: null)) || 'executor.type' | "missing required field 'executor.type'"
        'unknown executor type' | stageWith(executor: exec(type: 'foo')) || 'executor.type' | "unknown executor 'foo'; known executors are api, agent-cli, program, command"
        'missing instructions' | stageWith(instructions: null) || 'instructions' | "missing required field 'instructions'"
        'missing advancement' | stageWith(advancement: null) || 'advancement' | "missing required field 'advancement'"
        'unknown advancement' | stageWith(advancement: 'later') || 'advancement' | "unknown advancement 'later'; known modes are auto, manual"
        'output without id' | stageWith(outputs: [new ArtifactOutputDto(null)]) || 'outputs[0].id' | "missing required field 'id'"
        'internal input without ref' | stageWith(inputs: [
            new ArtifactInputDto.Internal(null)
        ]) || 'inputs[0].producerOutputId' | "missing required field 'producerOutputId'"
    }

    // FR13, UX1 of extract-agent-round-runner: a judge check's executor block gets the stage block's
    //     shape checks, located under verify[<i>].executor; an absent one is the mapper's to report
    def "a judge check's executor block is shape-checked at its own location: #scenario"() {
        given:
        def stage = stageWith(verify: [
            new VerifyCheckDto.Command('true', null),
            new VerifyCheckDto.Judge('accept.md', block, null)
        ])

        expect:
        StructuralValidation.checkStage('stages/build/stage.yaml', stage)*.where() == expectedWhere

        where:
        scenario | block || expectedWhere
        'a sound block' | exec([:]) || []
        'no block (the mapper reports it)' | null || []
        'missing type' | exec(type: null) || ['verify[1].executor.type']
        'unknown type' | exec(type: 'foo') || ['verify[1].executor.type']
        'a sandbox binding' | exec(sandbox: new SandboxDto([], 'host')) || [
            'verify[1].executor.sandbox.binding'
        ]
        'a blank model on a command block' | exec(type: 'command', model: ' ') || ['verify[1].executor.model']
    }

    def "structural problems are all reported in one pass"() {
        given: 'a stage missing purpose and carrying an unknown executor type'
        def stage = stageWith(purpose: null, executor: exec(type: 'foo'))

        when:
        def errors = StructuralValidation.checkStage('stages/build/stage.yaml', stage)

        then: 'both problems appear, purpose first (declaration order)'
        errors.size() == 2
        (errors[0] as ConfigError).where() == 'purpose'
        (errors[1] as ConfigError).where() == 'executor.type'
    }

    def "an absent verify list and absent inputs/outputs are structurally clean"() {
        given: 'a minimal stage: no verify, no inputs, no outputs'
        def stage = new StageDto(
                'purpose', null, null,
                new ExecutorDto('api', 'model', null),
                'instructions.md', null, null, 'auto')

        expect: 'those sections are optional at the structural layer'
        StructuralValidation.checkStage('stages/build/stage.yaml', stage).isEmpty()
    }

    // --- stage.yaml: the sandbox block cannot weaken isolation (add-sandbox-core FR14) ----

    // FR14 delta-spec scenario: a repo asking for host execution or a named
    // adapter binding is rejected — binding lives only in factory config
    // Scenario: pipeline/pipeline-config / Host request from the repo is rejected
    def "a repo-declared sandbox binding (#binding) is a located error: a manifest cannot weaken isolation"() {
        when:
        def errors = StructuralValidation.checkStage('stages/build/stage.yaml',
                stageWith(executor: exec(sandbox: new SandboxDto(null, binding))))

        then: 'exactly one error locating executor.sandbox.binding'
        errors.size() == 1
        with(errors[0] as ConfigError) {
            file() == 'stages/build/stage.yaml'
            where() == 'executor.sandbox.binding'
            message() == "repo may not declare a sandbox binding '$binding'; adapter binding and any weakening live only in factory installation config (a stage manifest cannot weaken isolation)" as String
        }

        where:
        binding << ['host', 'container']
    }

    // FR14: an absent sandbox block, and a sandbox with no binding, are clean —
    // the check fires only on a present binding
    def "an absent sandbox and a binding-free sandbox contribute no error"() {
        expect: 'neither an absent sandbox nor a needs-only sandbox is flagged'
        StructuralValidation.checkStage('stages/build/stage.yaml',
                stageWith(executor: exec(sandbox: null))).isEmpty()
        StructuralValidation.checkStage('stages/build/stage.yaml',
                stageWith(executor: exec(sandbox: new SandboxDto(['x'], null)))).isEmpty()
    }

    // --- helpers -----------------------------------------------------------

    private static ExecutorDto exec(Map overrides) {
        new ExecutorDto(
                overrides.containsKey('type') ? overrides.type : 'agent-cli',
                overrides.containsKey('model') ? overrides.model : 'model',
                overrides.containsKey('settings') ? overrides.settings : null,
                overrides.containsKey('sandbox') ? overrides.sandbox : null)
    }

    private static StageDto stageWith(Map overrides) {
        new StageDto(
                overrides.containsKey('purpose') ? overrides.purpose : 'purpose',
                overrides.containsKey('inputs') ? overrides.inputs : [new ArtifactInputDto.Source()],
                overrides.containsKey('outputs') ? overrides.outputs : [
                    new ArtifactOutputDto('impl-diff')
                ],
                overrides.containsKey('executor') ? overrides.executor : new ExecutorDto('agent-cli', 'model', null),
                overrides.containsKey('instructions') ? overrides.instructions : 'instructions.md',
                overrides.containsKey('verify') ? overrides.verify : [
                    new VerifyCheckDto.Command('true', null)
                ],
                overrides.containsKey('autonomy') ? overrides.autonomy : null,
                overrides.containsKey('advancement') ? overrides.advancement : 'auto')
    }
}
