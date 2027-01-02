package com.github.oinsio.gnomish.domain.pipeline

import com.github.oinsio.gnomish.domain.engine.DecisionScope
import spock.lang.Specification

/**
 * ArbiterOptionRule: a rule whose {@code by} lists {@code arbiter} needs a stage that consults one,
 * and an option text names one rule of its stage (design D8 of add-signal-transitions, as amended
 * during task 7.2).
 *
 * <p>Implements FR1, FR9, UX1 of add-signal-transitions.
 */
class ArbiterOptionRuleSpec extends Specification {

    private static final DecisionsSection DECISIONS = new DecisionsSection(
    new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'm', [:]), 'rules.md', 3, DecisionScope.TASK)

    private static TransitionRule rule(String signal, String option, SignalSource... sources) {
        new TransitionRule(new Signal(signal), 'plan', sources as Set, OptionalInt.empty(), Optional.ofNullable(option))
    }

    private static StageDefinition stage(String name, DecisionsSection decisions, TransitionRule... rules) {
        new StageDefinition(name, "Purpose of $name", [], [], new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'm', [:]),
        "stages/$name/instructions.md", [], new AutonomyLimits(2), AdvancementMode.AUTO, false, decisions, rules.toList(), Optional.empty())
    }

    private static ConfigError noArbiter(String stage, String signal) {
        new ConfigError("stages/$stage/stage.yaml", "on.${signal}.by",
                "rule '$signal' lists 'arbiter' under 'by', but the stage declares no 'decisions' section, so no arbiter " +
                "is consulted there; declare 'decisions', or remove 'arbiter' from 'by' together with the rule's 'option'")
    }

    private static ConfigError sameOption(String stage, String signal, String first) {
        new ConfigError("stages/$stage/stage.yaml", "on.${signal}.option",
                "rule '$signal' declares the same 'option' text as rule '$first', so a choice of it would give two " +
                "signals; give each rule of the stage an option text of its own")
    }

    def "FR9: a rule by #sources on a stage with no decisions section is refused at the rule's by"() {
        expect:
        ArbiterOptionRule.validate([
            stage('implement', null, rule('plan-invalid', 'The plan is wrong', *sources))
        ]) == [
            noArbiter('implement', 'plan-invalid')
        ]

        where:
        sources << [
            [SignalSource.ARBITER],
            [
                SignalSource.STAGE,
                SignalSource.ARBITER,
                SignalSource.HUMAN
            ]
        ]
    }

    def "FR9: #what yields no error"() {
        expect:
        ArbiterOptionRule.validate([subject]) == []

        where:
        what | subject
        'a rule for the arbiter beside a decisions section' | stage('implement', DECISIONS, rule('plan-invalid', 'The plan is wrong', SignalSource.ARBITER))
        'a rule for a human alone on a stage with no arbiter' | stage('implement', null, rule('plan-invalid', null, SignalSource.HUMAN))
        'a rule for the stage alone on a stage with no arbiter' | stage('implement', null, rule('plan-invalid', null, SignalSource.STAGE))
        'two rules with option texts of their own' | stage('implement', DECISIONS, rule('plan-invalid', 'The plan is wrong', SignalSource.ARBITER),
                rule('split-task', 'The task is too large', SignalSource.ARBITER))
        'two rules with no option' | stage('implement', DECISIONS, rule('plan-invalid', null, SignalSource.HUMAN), rule('split-task', null, SignalSource.HUMAN))
    }

    def "FR9: two stages may offer one option text"() {
        expect:
        ArbiterOptionRule.validate(['implement', 'review'].collect {
            stage(it, DECISIONS, rule('plan-invalid', 'The plan is wrong', SignalSource.ARBITER))
        }) == []
    }

    // D8: the console form is the one a choice is compared in, so what loads is never ambiguous
    def "FR1: a second rule whose option reads as '#second' beside '#first' is refused: #refused"() {
        expect:
        ArbiterOptionRule.validate([
            stage('implement', DECISIONS, rule('plan-invalid', first, SignalSource.ARBITER), rule('split-task', second, SignalSource.ARBITER))
        ]) == (refused ? [
            sameOption('implement', 'split-task', 'plan-invalid')
        ] : [])

        where:
        first | second || refused
        'The plan is wrong' | 'The plan is wrong' || true
        'The plan\u0007 is wrong' | com.github.oinsio.gnomish.untrustedtext.UntrustedText.manifest('The plan\u0007 is wrong').forConsole() || true
        'The plan is wrong' | 'the plan is wrong' || false
        'The plan is wrong' | 'The plan is wrong ' || false
    }

    def "UX1: every offending rule of every stage is reported, in declaration order, a third repeat beside the second"() {
        expect:
        ArbiterOptionRule.validate([
            stage('implement', null, rule('one', 'same', SignalSource.ARBITER), rule('two', 'same', SignalSource.ARBITER)),
            stage('review', DECISIONS, rule('three', 'same', SignalSource.ARBITER), rule('four', 'same', SignalSource.ARBITER), rule('five', 'same', SignalSource.ARBITER))
        ]) == [
            noArbiter('implement', 'one'),
            noArbiter('implement', 'two'),
            sameOption('implement', 'two', 'one'),
            sameOption('review', 'four', 'three'),
            sameOption('review', 'five', 'three')
        ]
    }

    def "the returned error list is immutable"() {
        when:
        ArbiterOptionRule.validate([]).add(noArbiter('implement', 'plan-invalid'))

        then:
        thrown(UnsupportedOperationException)
    }
}
