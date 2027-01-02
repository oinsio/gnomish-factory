package com.github.oinsio.gnomish.domain.pipeline

import spock.lang.Specification

/**
 * StageSignalExecutorRule: a rule whose {@code by} lists {@code stage} needs an executor that can
 * give a signal, and the {@code command} built-in, judged here by its one statement {@link
 * BuiltInExecutors#COMMAND_GIVES_SIGNALS}, cannot (design D24 of add-signal-transitions).
 *
 * <p>Implements FR1, FR5, UX1 of add-signal-transitions.
 */
class StageSignalExecutorRuleSpec extends Specification {

    private static TransitionRule rule(String signal, SignalSource... sources) {
        new TransitionRule(new Signal(signal), 'fix', sources as Set, OptionalInt.empty(), Optional.empty())
    }

    private static StageDefinition stage(String name, ExecutorType type, TransitionRule... rules) {
        new StageDefinition(name, "Purpose of $name", [], [],
        new StageDefinition.Executor(type, '', [:], Sandbox.none(), null,
        type == ExecutorType.COMMAND ? new CommandLine('make it') : null),
        "stages/$name/instructions.md", [], new AutonomyLimits(2), AdvancementMode.AUTO, false, null, rules.toList(), Optional.empty())
    }

    private static ConfigError refused(String stage, String signal) {
        new ConfigError("stages/$stage/stage.yaml", "on.${signal}.by",
                "rule '$signal' lists 'stage' under 'by', but executor type 'command' resolves to the built-in " +
                "executor 'command', which gives no signal; give the stage an executor that can (type agent-cli, or a " +
                "program whose describe lists 'signals'), or remove 'stage' from 'by'")
    }

    def "FR5: a command stage's rule by #sources is refused at the rule's by, naming the built-in"() {
        expect:
        StageSignalExecutorRule.validate([
            stage('gate', ExecutorType.COMMAND, rule('failed', *sources))
        ]) == [refused('gate', 'failed')]

        where:
        sources << [
            [SignalSource.STAGE],
            [
                SignalSource.STAGE,
                SignalSource.ARBITER,
                SignalSource.HUMAN
            ]
        ]
    }

    def "FR5: a command stage whose rules list only the arbiter or a human yields no error"() {
        expect:
        StageSignalExecutorRule.validate([
            stage('gate', ExecutorType.COMMAND, rule('failed', SignalSource.HUMAN), rule('replan', SignalSource.ARBITER)),
            stage('plain', ExecutorType.COMMAND)
        ]) == []
    }

    def "UX1: every offending rule of every stage is reported, in declaration order"() {
        expect:
        StageSignalExecutorRule.validate([
            stage('gate', ExecutorType.COMMAND, rule('failed', SignalSource.STAGE), rule('replan', SignalSource.HUMAN), rule('again', SignalSource.STAGE)),
            stage('review', ExecutorType.AGENT_CLI, rule('needs-revision', SignalSource.STAGE)),
            stage('lint', ExecutorType.COMMAND, rule('dirty', SignalSource.STAGE))
        ]) == [
            refused('gate', 'failed'),
            refused('gate', 'again'),
            refused('lint', 'dirty')
        ]
    }

    // A program and claude are judged by their describe; an api stage has its one error from ApiExecutorRule
    def "FR5: a #type stage's rule by the stage is not this rule's to judge"() {
        expect:
        StageSignalExecutorRule.validate([
            stage('review', type, rule('needs-revision', SignalSource.STAGE))
        ]) == []

        where:
        type << ExecutorType.values() - ExecutorType.COMMAND
    }

    def "UX1: an api stage with a rule by the stage yields one error, the api one"() {
        given:
        def broken = stage('review', ExecutorType.API, rule('again', SignalSource.STAGE))
        def model = new PipelineDefinition(SchemaVersionRule.SUPPORTED_VERSION, new AutonomyLimits(2), [
            new StageDefinition(broken.name(), broken.purpose(), [], [], new StageDefinition.Executor(ExecutorType.API, 'm', [:]),
            broken.instructionsRef(), [], broken.limits(), broken.advancement(), false, null, [
                new TransitionRule(new Signal('again'), 'review', [SignalSource.STAGE] as Set, OptionalInt.empty(), Optional.empty())
            ], Optional.empty())
        ])

        expect:
        PipelineValidator.validate(model)*.where() == ['executor.type']
    }

    // D24: decided by the built-in's statement, so a built-in that came to give signals would be admitted
    def "FR5: the refusal follows the built-in's statement: giving signals #gives, #count error(s)"() {
        expect:
        StageSignalExecutorRule.validate([
            stage('gate', ExecutorType.COMMAND, rule('failed', SignalSource.STAGE))
        ], gives).size() == count

        where:
        gives || count
        true || 0
        false || 1
    }

    def "the returned error list is immutable"() {
        when:
        StageSignalExecutorRule.validate([]).add(refused('gate', 'failed'))

        then:
        thrown(UnsupportedOperationException)
    }
}
