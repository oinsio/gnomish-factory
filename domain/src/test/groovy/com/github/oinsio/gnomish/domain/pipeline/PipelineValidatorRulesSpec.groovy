package com.github.oinsio.gnomish.domain.pipeline

import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks

import java.time.Duration
import spock.lang.Specification

/**
 * The rules PipelineValidator runs, listed (design D16 of add-signal-transitions, the
 * TransitionGraphRule row): the validator is the one consumer of every pure load rule, so the list
 * of rules it runs is pinned here, each rule by a model that breaks that rule alone. A rule dropped
 * from the validator leaves its model loading clean, and its row turns red; a rule added to the
 * validator without a row here fails the documented-order list below.
 *
 * <p>The list, in the validator's order: SchemaVersionRule, TrackerConfigRule, StageOrderRule,
 * TransitionGraphRule, ArtifactGraphRule (the path walk of D4), StageSanityRule, ApiExecutorRule,
 * StageSignalExecutorRule, ArbiterOptionRule, ExecutorReferenceRule, VerdictCheckRule.
 *
 * <p>Implements D16 of add-signal-transitions; FR8 of load-pipeline-config.
 */
class PipelineValidatorRulesSpec extends Specification {

    /** Every rule the validator runs, in its documented order, each applied as the validator applies it. */
    private static final List<Map.Entry<String, Closure<List<ConfigError>>>> RULES = [
        Map.entry('SchemaVersion', { PipelineDefinition m ->
            SchemaVersionRule.validate(m.schemaVersion())
        }),
        Map.entry('TrackerConfig', { PipelineDefinition m ->
            TrackerConfigRule.validate(m.tracker())
        }),
        Map.entry('StageOrder', { PipelineDefinition m ->
            StageOrderRule.validate(m.stages())
        }),
        Map.entry('TransitionGraph', { PipelineDefinition m ->
            TransitionGraphRule.validate(m)
        }),
        Map.entry('ArtifactGraph', { PipelineDefinition m ->
            ArtifactGraphRule.validate(m)
        }),
        Map.entry('StageSanity', { PipelineDefinition m ->
            StageSanityRule.validate(PipelineStages.all(m))
        }),
        Map.entry('ApiExecutor', { PipelineDefinition m ->
            ApiExecutorRule.validate(PipelineStages.all(m))
        }),
        Map.entry('StageSignalExecutor', { PipelineDefinition m ->
            StageSignalExecutorRule.validate(PipelineStages.all(m))
        }),
        Map.entry('ArbiterOption', { PipelineDefinition m ->
            ArbiterOptionRule.validate(PipelineStages.all(m))
        }),
        Map.entry('ExecutorReference', { PipelineDefinition m ->
            ExecutorReferenceRule.validate(m)
        }),
        Map.entry('VerdictCheck', { PipelineDefinition m ->
            VerdictCheckRule.validate(m)
        }),
    ]

    private static List<ConfigError> rule(String name, PipelineDefinition model) {
        RULES.find { it.key == name }.value.call(model)
    }

    def "the validator runs the #ruleName rule"() {
        when:
        List<ConfigError> errors = PipelineValidator.validate(model)

        then: 'the model breaks this rule alone, and the validator reports exactly its errors'
        !rule(ruleName, model).isEmpty()
        errors == rule(ruleName, model)

        where:
        ruleName | model
        'SchemaVersion' | pipeline([plan()], '999')
        'TrackerConfig' | pipeline([plan()], SchemaVersionRule.SUPPORTED_VERSION, new TrackerConfig('github', 0))
        'StageOrder' | pipeline([])
        'TransitionGraph' | undeclaredTargetModel()
        'ArtifactGraph' | skippedProducerModel()
        'StageSanity' | pipeline([
            stage('plan', [], [], executor(''))
        ])
        'ApiExecutor' | pipeline([
            stage('plan', [], [], new StageDefinition.Executor(ExecutorType.API, 'm', [:]))
        ])
        'StageSignalExecutor' | pipeline([
            stage('plan', [], [], command(), [], [
                rule('again', 'plan')
            ])
        ])
        'ArbiterOption' | pipeline([
            stage('plan', [], [], executor(), [
                VerifyChecks.command('./gradlew check')
            ], [forArbiter('again', 'plan')])
        ])
        'ExecutorReference' | pipeline([
            stage('plan', [], [], new StageDefinition.Executor(ExecutorType.PROGRAM, '', [:]))
        ])
        'VerdictCheck' | pipeline([
            stage('plan', [], [], executor(), [
                VerifyChecks.external('ci', VerifyCheck.Executor.SCM_STATUS, Duration.ofSeconds(30),
                Duration.ofMinutes(10), VerifyCheck.TimeoutClass.QUALITY)
            ])
        ])
    }

    // Scenario: pipeline/pipeline-config / A rule that targets an undeclared stage is rejected
    def "the transition graph's undeclared target reaches the load errors through the validator"() {
        expect:
        PipelineValidator.validate(undeclaredTargetModel()) == TransitionGraphRule.validate(undeclaredTargetModel())
        TransitionGraphRule.validate(undeclaredTargetModel())*.message().every {
            it.contains("'nowhere'") && it.contains("'needs-revision'")
        }
    }

    // Scenario: pipeline/pipeline-config / A required input with no producer on one path is rejected
    def "the artifact path walk reaches the load errors through the validator"() {
        expect:
        PipelineValidator.validate(skippedProducerModel()) == ArtifactGraphRule.validate(skippedProducerModel())
        ArtifactGraphRule.validate(skippedProducerModel())*.message().every {
            it.contains("'code-fix'")
        }
    }

    def "a model breaking every rule yields every rule's errors in the documented order"() {
        given:
        PipelineDefinition model = everyRuleBrokenModel()

        expect: 'each listed rule contributes'
        RULES.every { !it.value.call(model).isEmpty() }

        and: 'the validator reports the listed rules, concatenated in order, and nothing else'
        PipelineValidator.validate(model) == RULES.collectMany {
            it.value.call(model)
        }
    }

    // --- fixtures -----------------------------------------------------------

    private static StageDefinition.Executor executor(String model = 'claude-sonnet-4-5') {
        new StageDefinition.Executor(ExecutorType.AGENT_CLI, model, [:])
    }

    private static StageDefinition.Executor command() {
        new StageDefinition.Executor(ExecutorType.COMMAND, '', [:], Sandbox.none(), null, new CommandLine('make plan'))
    }

    private static StageDefinition stage(
            String name,
            List<ArtifactInput> inputs,
            List<String> outputIds,
            StageDefinition.Executor executor = executor(),
            List<VerifyCheck> verify = [
                VerifyChecks.command('./gradlew check')
            ],
            List<TransitionRule> rules = [],
            StageExit exit = null) {
        new StageDefinition(
                name, "Purpose of $name", inputs, outputIds.collect {
                    new ArtifactOutput(it)
                }, executor,
                "stages/$name/instructions.md", verify, new AutonomyLimits(3), AdvancementMode.AUTO,
                false, null, rules, Optional.ofNullable(exit))
    }

    private static StageDefinition plan() {
        stage('plan', [new ArtifactInput.Source()], ['plan-out'])
    }

    private static PipelineDefinition pipeline(
            List<StageDefinition> mainLine,
            String version = SchemaVersionRule.SUPPORTED_VERSION,
            TrackerConfig tracker = null,
            List<StageDefinition> sideStages = []) {
        new PipelineDefinition(version, new AutonomyLimits(3), mainLine, tracker, [], [], sideStages)
    }

    private static TransitionRule rule(String signal, String target) {
        new TransitionRule(new Signal(signal), target, [SignalSource.STAGE] as Set, OptionalInt.empty(), Optional.empty())
    }

    /** A rule for an arbiter; no stage here declares one. */
    private static TransitionRule forArbiter(String signal, String target) {
        new TransitionRule(new Signal(signal), target, [SignalSource.ARBITER] as Set, OptionalInt.empty(), Optional.of('again'))
    }

    /** FR3 of add-signal-transitions: a rule whose target is in neither list. */
    private static PipelineDefinition undeclaredTargetModel() {
        pipeline([
            stage('plan', [], [], executor(), [
                VerifyChecks.command('./gradlew check')
            ], [
                rule('needs-revision', 'nowhere')
            ])
        ])
    }

    /** FR4 of add-signal-transitions: review-code may jump to archive past fix-code, the only producer of code-fix. */
    private static PipelineDefinition skippedProducerModel() {
        List<VerifyCheck> verify = [
            VerifyChecks.command('./gradlew check')
        ]
        pipeline([
            stage('implement', [], ['code']),
            stage('review-code', [
                new ArtifactInput.Internal('code')
            ], ['code-review'], executor(), verify, [
                rule('clean', 'archive')
            ]),
            stage('fix-code', [
                new ArtifactInput.Internal('code-review')
            ], ['code-fix']),
            stage('archive', [
                new ArtifactInput.Internal('code-fix')
            ], []),
        ])
    }

    /** One model that breaks every rule at once. */
    private static PipelineDefinition everyRuleBrokenModel() {
        pipeline([
            stage('plan', [
                new ArtifactInput.Internal('missing-out')
            ], ['plan-out'], executor(''), [
                VerifyChecks.command('./gradlew check')
            ], [
                rule('needs-revision', 'nowhere')
            ]),
            stage('plan', [], [], new StageDefinition.Executor(ExecutorType.PROGRAM, '', [:]), [
                VerifyChecks.external('ci', VerifyCheck.Executor.SCM_STATUS, Duration.ofSeconds(30),
                Duration.ofMinutes(10), VerifyCheck.TimeoutClass.QUALITY)
            ]),
        ], '999', new TrackerConfig('github', 0), [
            stage('orphan', [], [], new StageDefinition.Executor(ExecutorType.API, 'm', [:]), [
                VerifyChecks.command('./gradlew check')
            ], [
                forArbiter('replan', 'orphan')
            ], new StageExit.End()),
            stage('gate', [], [], command(), [], [
                rule('again', 'orphan')
            ], new StageExit.End())
        ])
    }
}
