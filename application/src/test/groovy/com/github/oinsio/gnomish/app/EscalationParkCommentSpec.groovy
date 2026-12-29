package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.ConsultOption
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionCapReached
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedConsult
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.status.DecisionLines
import com.github.oinsio.gnomish.status.ReportPlane
import com.github.oinsio.gnomish.status.TrackerCommentLimit
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * EscalationParkComment: the one composition of an escalation park's tracker comment (design D9 as
 * amended 2026-12-07, task 6.3, of add-decision-arbiter) — the question, then the task's decisions
 * as the {@code Decisions:} block every tracker report prints, then the reason's return path.
 *
 * <p>FR8, D9 of add-decision-arbiter; FR13, UX3 of add-tracker-port.
 */
class EscalationParkCommentSpec extends Specification {

    private static final Instant AT = Instant.parse('2026-12-07T10:00:00Z')

    static final EscalationReport QUESTION = new EscalationReport.DecisionNeeded(
    UntrustedText.agent('Which approach?'), ConsultOptions.ofGnome([
        UntrustedText.agent('A'),
        UntrustedText.agent('B')
    ]))

    static final List<Decision> TWO = [
        new Decision('use postgres', 'plan', 'claude@built-in', AT, DecisionScope.TASK),
        new Decision('keep the schema', 'build', 'tracker', AT, DecisionScope.TASK)
    ]

    def "FR8, D9: the question, then the decisions block, then the return path, a blank line between"() {
        when:
        def comment = EscalationParkComment.compose(QUESTION, new Position.AtStage('build'), RuleFreeLaw.DEFINITION, TWO, '')

        then: 'exactly the three sections, the middle one the block a tracker report prints'
        comment == TerminalOutcomeRender.renderEscalation(QUESTION, ReportPlane.COMMENT) +
                '\n\n' + DecisionLines.block(TWO, ReportPlane.COMMENT) +
                '\n' + EscalationParkComment.REPLY_REQUIRED_RETURN_PATH
    }

    def "FR8: a task with no decision gets the question and the return path only"() {
        expect:
        EscalationParkComment.compose(QUESTION, new Position.AtStage('build'), RuleFreeLaw.DEFINITION, [], '') ==
        TerminalOutcomeRender.renderEscalation(QUESTION, ReportPlane.COMMENT) +
        '\n\n' + EscalationParkComment.REPLY_REQUIRED_RETURN_PATH
    }

    def "UX3: an infra-kind park takes the fix-and-return sentence, the decisions still listed"() {
        given:
        def infra = new EscalationReport.CannotVerify(new CheckRef(0, UntrustedText.manifest('command:test')),
                UntrustedText.subprocess('timed out'), UntrustedText.subprocess(''))

        when:
        def comment = EscalationParkComment.compose(infra, new Position.AtStage('build'), RuleFreeLaw.DEFINITION, TWO, '')

        then:
        comment.endsWith('\n\n' + EscalationParkComment.INFRA_RETURN_PATH)
        comment.contains('Decisions:\n  - #1')
    }

    // FR12, D16, UX3 of model-task-run-aggregate: an escalation that parks for the task itself and asks
    // no question needs no reply; the return path says the reply is optional and is recorded.
    def "FR12: a #kind park ends with the sentence that makes a reply optional, the decisions still listed"() {
        when:
        def comment = EscalationParkComment.compose(report, new Position.AtStage('build'), RuleFreeLaw.DEFINITION, TWO, '')

        then:
        comment == TerminalOutcomeRender.renderEscalation(report, ReportPlane.COMMENT) +
                '\n\n' + DecisionLines.block(TWO, ReportPlane.COMMENT) +
                '\n' + EscalationParkComment.REPLY_OPTIONAL_RETURN_PATH
        !comment.contains(EscalationParkComment.REPLY_REQUIRED_RETURN_PATH)

        where:
        kind | report
        'AttemptsExhausted' | new EscalationReport.AttemptsExhausted(3)
        'BudgetExhausted' | new EscalationReport.BudgetExhausted(UntrustedText.agent('token bound 1000'))
    }

    // NFR-R3, D16: the decision list is a part of the fit; the question and its options are fixed.
    // Scenario: observability/status-report / A long decision list is shortened before the question
    def "D16: a park whose decision list alone exceeds the budget keeps the whole question, its options and the newest decisions"() {
        given: 'a long question with long options, and a decision list over the budget on its own'
        def question = new EscalationReport.DecisionNeeded(UntrustedText.agent('Q-START ' + 'q' * 5_000 + ' Q-END'), ConsultOptions.ofGnome([
            UntrustedText.agent('OPTION-A ' + 'a' * 2_000),
            UntrustedText.agent('OPTION-B ' + 'b' * 2_000)
        ]))
        def decisions = (1..60).collect {
            new Decision("decision ${it} " + 'd' * 600, 'build', 'tracker', AT, DecisionScope.TASK)
        }
        def rendered = TerminalOutcomeRender.renderEscalation(question, ReportPlane.COMMENT)
        assert DecisionLines.block(decisions, ReportPlane.COMMENT).length() > TrackerCommentLimit.BUDGET_CHARS

        when:
        def comment = EscalationParkComment.compose(question, new Position.AtStage('build'), RuleFreeLaw.DEFINITION, decisions, '')
        def lines = comment.readLines()

        then: 'within the budget, the question and its options whole, first'
        comment.length() <= TrackerCommentLimit.BUDGET_CHARS
        comment.startsWith(rendered + '\n\nDecisions:\n')

        and: 'the newest decisions, under one line naming how many are not listed and gnomish status'
        def notice = lines.find { it.contains('not listed here') }
        def omitted = (notice =~ /\((\d+) decisions not listed here; `gnomish status` lists every decision\)/)[0][1] as int
        omitted> 0
        lines.count {
            it ==~ /  - #[0-9]+ \(by tracker\) \[stage: build\]/
        } == 60 - omitted
        lines.contains('  - #60 (by tracker) [stage: build]')
        !lines.contains('  - #1 (by tracker) [stage: build]')

        and: 'then the return path'
        comment.endsWith('\n\n' + EscalationParkComment.REPLY_REQUIRED_RETURN_PATH)
    }

    // UX2: the arbiter's analysis is part of the question's head, which the fit never shortens
    def "UX2: a park after a consult that could not decide carries the arbiter's analysis between the question and the decisions"() {
        given:
        def asked = new EscalationReport.DecisionNeeded(UntrustedText.agent('Which approach?'), ConsultOptions.ofGnome([UntrustedText.agent('A')]), [
            new RecordedConsult('claude@built-in', DecisionScope.TASK, AT, new RecordedConsult.CannotDecide(UntrustedText.agent('no rule')), [])
        ])

        when:
        def comment = EscalationParkComment.compose(asked, new Position.AtStage('build'), RuleFreeLaw.DEFINITION, TWO, '')

        then:
        comment == TerminalOutcomeRender.renderEscalation(asked, ReportPlane.COMMENT) + '\n\n' +
                DecisionLines.block(TWO, ReportPlane.COMMENT) +
                '\n' + EscalationParkComment.REPLY_REQUIRED_RETURN_PATH
        comment.indexOf('could not decide') <comment.indexOf('Decisions:')
    }

    // FR6, NFR-R3: the cap's consult history repeats records the decision list carries, so it collapses first
    // Scenario: observability/status-report / The consult history collapses before the list shortens
    def "FR6: a cap park over the budget collapses its consult history to one line before any decision leaves the list"() {
        given: 'a spent cap whose history and the full decision list together exceed the budget, the list alone fits'
        def decided = (1..9).collect {
            new Decision("choice ${it} " + 'c' * 2_000, 'plan', 'claude@built-in', AT, DecisionScope.STAGE)
        }
        def asked = new EscalationReport.DecisionNeeded(UntrustedText.agent('Which approach?'), ConsultOptions.ofGnome([UntrustedText.agent('A')]), [],
        new DecisionCapReached(9, decided))
        def full = TerminalOutcomeRender.renderEscalation(asked, ReportPlane.COMMENT) + '\n\n' +
                DecisionLines.block(decided, ReportPlane.COMMENT)
        assert full.length() > TrackerCommentLimit.BUDGET_CHARS
        assert DecisionLines.block(decided, ReportPlane.COMMENT).length() <TrackerCommentLimit.BUDGET_CHARS - 2_000

        when:
        def comment = EscalationParkComment.compose(asked, new Position.AtStage('build'), RuleFreeLaw.DEFINITION, decided, '')

        then: 'the head whole, the history as its one line, every decision listed'
        comment.startsWith(DecisionNeededRender.head(asked, ReportPlane.COMMENT) + DecisionNeededRender.historyShort(asked) +
                '\n\n' + DecisionLines.block(decided, ReportPlane.COMMENT))
        !comment.contains('not listed here')

        and: 'the history is replaced by one line, and the comment is within the budget'
        DecisionNeededRender.historyShort(asked).substring(1).readLines().size() == 1
        !comment.contains("Consult history, the arbiter's decisions")
        comment.length() <= TrackerCommentLimit.BUDGET_CHARS
    }

    // FR6: a cap park within the budget keeps the history whole
    def "FR6: a cap park within the budget carries the consult history whole"() {
        given:
        def asked = new EscalationReport.DecisionNeeded(UntrustedText.agent('Which approach?'), ConsultOptions.ofGnome([UntrustedText.agent('A')]), [],
        new DecisionCapReached(1, [TWO[0]]))

        expect:
        EscalationParkComment.compose(asked, new Position.AtStage('build'), RuleFreeLaw.DEFINITION, TWO, '').startsWith(
                TerminalOutcomeRender.renderEscalation(asked, ReportPlane.COMMENT) + '\n\nDecisions:\n')
        TerminalOutcomeRender.renderEscalation(asked, ReportPlane.COMMENT).contains("Consult history, the arbiter's decisions")
    }

    // D11 of add-signal-transitions: the re-park of a stopped transition names the signals a human may give
    def "FR7 of add-signal-transitions: a stopped transition's comment is its report, the Signal: lines, the decisions and the reply-required path"() {
        when:
        def comment = EscalationParkComment.compose(TransitionStoppedRenderSpec.STOPPED, new Position.AtStage('build'), TransitionStoppedRenderSpec.LAW, TWO, '')

        then:
        comment == TransitionStoppedRender.head(TransitionStoppedRenderSpec.STOPPED, ReportPlane.COMMENT) +
                '\nA reply may name one of these signals on its first line:\nSignal: again\nSignal: rework' +
                '\n\n' + DecisionLines.block(TWO, ReportPlane.COMMENT) +
                '\n' + EscalationParkComment.REPLY_REQUIRED_RETURN_PATH
    }

    def "a law that gives a human signals adds none to the comment of a kind that names no signal: #report.class.simpleName"() {
        expect:
        EscalationParkComment.compose(report, new Position.AtStage('build'), TransitionStoppedRenderSpec.LAW, TWO, '') == EscalationParkComment.compose(report, new Position.AtStage('build'), RuleFreeLaw.DEFINITION, TWO, '')

        where:
        report << [
            new EscalationReport.AttemptsExhausted(3)
        ]
    }

    // Scenario: pipeline/decision-arbiter / A human sees the law's options in the park report
    def "FR9, UX3 of add-signal-transitions: the park of a question the arbiter could not decide lists the gnome's options, the law's and the signals a human may give"() {
        given:
        def asked = new EscalationReport.DecisionNeeded(UntrustedText.agent('Which approach?'), new ConsultOptions([
            UntrustedText.agent('patch it'),
            UntrustedText.agent('rewrite it')
        ], [
            new ConsultOption.Law(UntrustedText.manifest('Return the plan'), new Signal('replan'))
        ]), [
            new RecordedConsult('claude@built-in', DecisionScope.TASK, Instant.EPOCH, new RecordedConsult.CannotDecide(UntrustedText.agent('no rule')), [])
        ])

        when:
        def comment = EscalationParkComment.compose(asked, new Position.AtStage('build'), TransitionStoppedRenderSpec.LAW, TWO, '')

        then:
        comment == DecisionNeededRender.head(asked, ReportPlane.COMMENT) +
                '\nA reply may name one of these signals on its first line:\nSignal: again\nSignal: rework' +
                '\n\n' + DecisionLines.block(TWO, ReportPlane.COMMENT) +
                '\n' + EscalationParkComment.REPLY_REQUIRED_RETURN_PATH
        [
            'patch it',
            'rewrite it',
            'Return the plan',
            'replan'
        ].every {
            comment.contains(it)
        }
    }
}
