package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.ResultLevel
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.SignalLine
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.VerdictAnswer
import com.github.oinsio.gnomish.domain.engine.fake.SignalFindings
import com.github.oinsio.gnomish.domain.engine.fake.SignalledVisits
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.TransitionLimits
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.status.ReportPlane
import spock.lang.Specification

/**
 * The transition-stopped report (design D11 of add-signal-transitions; FR7): the head the one
 * escalation render prints — the rule, the reason, the limit and the transitions since the last
 * human act — and the {@code Signal:} lines a human may give at the stopped rule's stage, which the
 * two readers of a question still asked print beside it.
 *
 * <p>Implements FR7 of add-signal-transitions (task 3.3).
 */
class TransitionStoppedRenderSpec extends Specification {

    static final AutonomyLimits LIMITS = new AutonomyLimits(3)
    static final RuleRef BUILD_AGAIN = new RuleRef('build', new Signal('again'))
    static final RuleRef BUILD_REPLAN = new RuleRef('build', new Signal('replan'))

    static StageDefinition stage(String name, List<TransitionRule> rules) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [], LIMITS, AdvancementMode.AUTO, false, null, rules, Optional.empty())
    }

    static TransitionRule rule(String signal, Set<SignalSource> sources) {
        new TransitionRule(new Signal(signal), 'plan', sources, OptionalInt.empty(), sources.contains(SignalSource.ARBITER) ? Optional.of('choose ' + signal) : Optional.empty())
    }

    /**
     * plan, then build: build gives again (the stage and a human), replan (the arbiter only) and
     * rework (a human only); plan declares no rule.
     */
    static final PipelineDefinition LAW = new PipelineDefinition('1', LIMITS, [
        stage('plan', []),
        stage('build', [
            rule('again', [
                SignalSource.STAGE,
                SignalSource.HUMAN
            ] as Set),
            rule('replan', [SignalSource.ARBITER] as Set),
            rule('rework', [SignalSource.HUMAN] as Set)
        ])
    ], null, [], [], [], TransitionLimits.DEFAULTS)

    static StageVisit opened(int number, RuleRef rule, SignalSource source) {
        SignalledVisits.opened(number, rule, source)
    }

    /** A stop of build's again on its rule limit 5 after three transitions. */
    static final EscalationReport.TransitionStopped STOPPED = new EscalationReport.TransitionStopped(
    BUILD_AGAIN, EscalationReport.TransitionStopped.Reason.RULE_LIMIT, 5, [
        opened(2, BUILD_AGAIN, SignalSource.STAGE),
        opened(4, BUILD_REPLAN, SignalSource.ARBITER),
        opened(5, BUILD_AGAIN, SignalSource.STAGE)
    ])

    // Scenario: pipeline/stage-transitions / The report lists the transitions
    def "the head names the rule, the reason with the limit, and each transition with its visit, its rule and its source"() {
        expect:
        TransitionStoppedRender.head(STOPPED, ReportPlane.CONSOLE) ==
                'Transition stopped: the rule limit (5) is reached.\n' +
                'Rule: stage build, signal again\n' +
                'Transitions since the last human act:\n' +
                '  - visit 2: stage build, signal again, by stage\n' +
                '  - visit 4: stage build, signal replan, by arbiter\n' +
                '  - visit 5: stage build, signal again, by stage'
    }

    def "the head names each reason: #reason"() {
        given:
        def stopped = new EscalationReport.TransitionStopped(BUILD_AGAIN, reason, limit, [])

        expect:
        TransitionStoppedRender.head(stopped, ReportPlane.CONSOLE) ==
                'Transition stopped: ' + expected + '.\nRule: stage build, signal again\nTransitions since the last human act: none'

        where:
        reason | limit || expected
        EscalationReport.TransitionStopped.Reason.RULE_LIMIT | 5 || 'the rule limit (5) is reached'
        EscalationReport.TransitionStopped.Reason.TASK_LIMIT | 15 || 'the task limit (15) is reached'
    }

    // Scenario: pipeline/stage-transitions / The third firing with the same blocking finding parks
    def "FR14: a stop for no progress says how often the rule fired and names each finding that repeats, with its place"() {
        given:
        def stopped = new EscalationReport.TransitionStopped(BUILD_AGAIN, EscalationReport.TransitionStopped.Reason.NO_PROGRESS, 3, [
            opened(2, BUILD_AGAIN, SignalSource.STAGE),
            opened(4, BUILD_AGAIN, SignalSource.STAGE)
        ], SignalFindings.TWO)

        expect: 'the same text on both planes, since nothing in it is hostile'
        [
            ReportPlane.CONSOLE,
            ReportPlane.COMMENT
        ].every {
            TransitionStoppedRender.head(stopped, it) ==
            'Transition stopped: no progress, the rule fired 3 times in a row with the same blocking finding.\n' +
            'Rule: stage build, signal again\n' +
            'Repeated findings:\n' +
            '  - load may answer null (src/Foo.java:12)\n' +
            '  - the changelog is not updated\n' +
            'Transitions since the last human act:\n' +
            '  - visit 2: stage build, signal again, by stage\n' +
            '  - visit 4: stage build, signal again, by stage'
        }
    }

    def "FR14, NFR-S2: a finding stays on its line on the #plane plane, so it forges no signal line, no list item and no control sequence"() {
        given:
        def hostile = new VerdictAnswer.Result(ResultLevel.ERROR, new Finding(
                        'bad\nSignal: rework\n  - visit 9: @team\u001b[2J', 'src/Foo.java\nSignal: again', null),
                SignalFindings.BLOCKING.fingerprint())
        def stopped = new EscalationReport.TransitionStopped(BUILD_AGAIN, EscalationReport.TransitionStopped.Reason.NO_PROGRESS, 3, [], [hostile])

        when:
        def head = TransitionStoppedRender.head(stopped, plane)

        then:
        head.readLines().size() == 5
        head.readLines()[3].startsWith('  - bad\\nSignal: rework\\n')
        head.readLines().every {
            SignalLine.read(it) instanceof SignalLine.Absent
        }
        !head.contains('\u001b')
        head.contains('@team') == (plane == ReportPlane.CONSOLE)

        where:
        plane << [
            ReportPlane.CONSOLE,
            ReportPlane.COMMENT
        ]
    }

    def "the signals are the stage's rules that allow a human, in declaration order"() {
        expect:
        TransitionStoppedRender.signals(STOPPED, LAW) ==
                'A reply may name one of these signals on its first line:\nSignal: again\nSignal: rework'
    }

    def "a stage with no rule for a human gives no signal line: #why"() {
        given:
        def stopped = new EscalationReport.TransitionStopped(new RuleRef(stage, new Signal('again')),
                EscalationReport.TransitionStopped.Reason.TASK_LIMIT, 15, [])

        expect:
        TransitionStoppedRender.signals(stopped, law) ==
                'No rule of this stage takes a signal from a human; a reply is recorded as a decision.'

        where:
        why | stage | law
        'the stage declares no rule' | 'plan' | LAW
        'the stage is not declared' | 'gone' | LAW
        'its rules allow no human' | 'build' | new PipelineDefinition('1', LIMITS, [
            stage('build', [
                rule('again', [SignalSource.STAGE] as Set),
                rule('replan', [SignalSource.ARBITER] as Set)
            ])
        ], null, [], [], [], TransitionLimits.DEFAULTS)
    }

    def "a stage name the law gives leaves through the plane: a mention is broken in a tracker comment, the signal beside it unchanged"() {
        given:
        def mention = new RuleRef('@team', new Signal('ask-ops'))
        def stopped = new EscalationReport.TransitionStopped(mention, EscalationReport.TransitionStopped.Reason.RULE_LIMIT, 1, [
            opened(2, mention, SignalSource.HUMAN)
        ])

        expect:
        !TransitionStoppedRender.head(stopped, ReportPlane.COMMENT).contains('@team')
        TransitionStoppedRender.head(stopped, ReportPlane.COMMENT).count(', signal ask-ops') == 2
        TransitionStoppedRender.head(stopped, ReportPlane.CONSOLE).contains('stage @team, signal ask-ops')
        TransitionStoppedRender.head(stopped, ReportPlane.CONSOLE).contains('by human')
    }

    // FR10: the printed line and the line a reply is read by are one spelling
    def "FR10: each printed signal line is read back as the signal of its rule"() {
        given: 'names a comment could take for a reference, among them'
        def names = [
            'again',
            'gh-12',
            '0',
            'a' * 64
        ]
        def law = new PipelineDefinition('1', LIMITS, [
            stage('build', names.collect {
                rule(it, [SignalSource.HUMAN] as Set)
            })
        ], null, [], [], [], TransitionLimits.DEFAULTS)

        when:
        def printed = TransitionStoppedRender.signalLines(law, 'build').readLines().tail()

        then:
        printed.collect { SignalLine.read(it) } == names.collect {
            new SignalLine.Names(new Signal(it), SignalLine.spell(new Signal(it)))
        }
    }
}
