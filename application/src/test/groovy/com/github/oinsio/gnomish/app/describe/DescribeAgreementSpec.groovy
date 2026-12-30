package com.github.oinsio.gnomish.app.describe

import com.github.oinsio.gnomish.domain.pipeline.ConfigError
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageExit
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule

/**
 * Whether a stage's program can give the signals the law lets the stage give (design D24 of
 * add-signal-transitions), judged by {@link DescribeAgreement} over the answers of real stand-in
 * programs: a rule whose {@code by} lists {@code stage} needs the capability {@code signals}. The
 * other agreements are {@code DescribePreflightSpec}'s and its siblings'.
 * Implements FR5, FR17 of add-signal-transitions.
 */
class DescribeAgreementSpec extends DescribePreflightSpecBase {

    private static TransitionRule rule(String signal, SignalSource... sources) {
        new TransitionRule(new Signal(signal), 'build', sources as Set, OptionalInt.empty(), Optional.empty())
    }

    private static StageDefinition ruled(String name, String executor, List<TransitionRule> rules, StageExit exit = null) {
        def plain = stage(name, executor)
        new StageDefinition(plain.name(), plain.purpose(), plain.inputs(), plain.outputs(), plain.executor(),
                plain.instructionsRef(), plain.verify(), plain.limits(), plain.advancement(), false, null, rules, Optional.ofNullable(exit))
    }

    private static ConfigError refused(String stage, String signal, String listed) {
        new ConfigError("stages/$stage/stage.yaml", "on.${signal}.by",
                "executor 'acme' does not declare the capability 'signals', which rule '$signal' of stage '$stage' needs " +
                "because its 'by' lists 'stage'; its describe lists $listed; use an executor that gives signals, or remove " +
                "'stage' from 'by'")
    }

    // Scenario: executor/wire-contract / A stage rule on an executor that gives no signal is refused before the first round
    def "FR5: a rule by #sources on a program whose describe lists #listed is refused, naming the executor, the stage and the rule"() {
        when:
        def outcome = preflight().describe(environment, law(['acme': describeAs(answer)],
        ruled('build', 'acme', [
            rule('needs-revision', *sources)
        ])))

        then:
        outcome == new DescribeOutcome.Invalid([
            refused('build', 'needs-revision', listed)
        ])

        where:
        answer | sources || listed
        'transform-only' | [SignalSource.STAGE] || 'no capability'
        'transform-poll' | [
            SignalSource.STAGE,
            SignalSource.HUMAN
        ] || 'poll'
    }

    // Scenario: executor/wire-contract / A rule for the arbiter or a human needs no capability of the stage's executor
    def "FR5: rules for the arbiter or a human alone need no capability of the stage's program"() {
        expect:
        preflight().describe(environment, law(['acme': describeAs('transform-only')],
        ruled('build', 'acme', [
            rule('replan', SignalSource.ARBITER),
            rule('again', SignalSource.HUMAN),
            rule('either', SignalSource.ARBITER, SignalSource.HUMAN)
        ]))) instanceof DescribeOutcome.Described
    }

    def "FR5: a program whose describe lists signals may hold a rule by the stage"() {
        expect:
        preflight().describe(environment, law(['acme': describeAs('transform-poll-signals')],
        ruled('build', 'acme', [
            rule('needs-revision', SignalSource.STAGE)
        ]))) instanceof DescribeOutcome.Described
    }

    def "FR2, UX1: every offending rule is reported, a side stage's included, and a stage with no declared program is not judged"() {
        given:
        def plain = law(['acme': describeAs('transform-only')],
        ruled('build', 'acme', [
            rule('again', SignalSource.STAGE),
            rule('replan', SignalSource.HUMAN),
            rule('redo', SignalSource.STAGE)
        ]),
        ruled('review', null, [
            rule('needs-revision', SignalSource.STAGE)
        ]))
        def aside = new PipelineDefinition(plain.schemaVersion(), plain.defaultLimits(), plain.stages(), null, plain.executors(), [], [
            ruled('revise', 'acme', [
                rule('back', SignalSource.STAGE)
            ], new StageExit.End())
        ])

        expect:
        preflight().describe(environment, aside) == new DescribeOutcome.Invalid([
            refused('build', 'again', 'no capability'),
            refused('build', 'redo', 'no capability'),
            refused('revise', 'back', 'no capability')
        ])
    }

    // Two facts of one describe, each with its own fix, so one preflight names both
    def "UX1: a program serving neither transform nor signals is refused for each"() {
        when:
        def outcome = preflight().describe(environment, law(['acme': describeAs('verdict-only')],
        ruled('build', 'acme', [
            rule('again', SignalSource.STAGE)
        ])))

        then:
        (outcome as DescribeOutcome.Invalid).errors()*.where() == [
            'executor.name',
            'on.again.by'
        ]
    }
}
