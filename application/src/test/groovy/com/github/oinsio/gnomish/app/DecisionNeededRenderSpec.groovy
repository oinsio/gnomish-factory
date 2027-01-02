package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.domain.engine.ConsultOption
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionCapReached
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.RecordedConsult
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.status.ReportPlane
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * DecisionNeededRender (UX2, NFR-O1, FR6 of add-decision-arbiter): the escalation of a question the
 * gnome asked names what the stage's arbiter made of it — none configured, could not decide with its
 * analysis, could not be consulted with the failure, or the cap spent with the consult history — each
 * in its own words, on both planes.
 */
class DecisionNeededRenderSpec extends Specification {

    static final Instant AT = Instant.parse('2026-12-07T10:00:00Z')
    static final UntrustedText QUESTION = UntrustedText.agent('Keep the old endpoint?')
    static final List<UntrustedText> OPTIONS = [
        UntrustedText.agent('keep it'),
        UntrustedText.agent('remove it')
    ]
    static final String ASKED = 'The gnome asked:\nKeep the old endpoint?\nOptions:\nkeep it\nremove it\n\n'

    static RecordedConsult consult(RecordedConsult.Outcome outcome) {
        new RecordedConsult('claude@built-in', DecisionScope.TASK, AT, outcome, [])
    }

    static String console(EscalationReport.DecisionNeeded report) {
        TerminalOutcomeRender.renderEscalation(report, ReportPlane.CONSOLE)
    }

    // Scenario: pipeline/decision-arbiter / No arbiter configured
    def "UX2: a request no arbiter was asked about states that no arbiter is configured"() {
        expect:
        console(new EscalationReport.DecisionNeeded(QUESTION, ConsultOptions.ofGnome(OPTIONS))) ==
                ASKED + 'No arbiter was configured for this stage when the question was asked; a human decides.'
    }

    // FR9, UX3 of add-signal-transitions: the origin of each option is visible to the human who decides
    def "UX3 of add-signal-transitions: the options the law added follow the gnome's, each with its signal, on #plane"() {
        given:
        def asked = new EscalationReport.DecisionNeeded(QUESTION, new ConsultOptions(OPTIONS, [
            new ConsultOption.Law(UntrustedText.manifest('Return the plan'), new Signal('plan-invalid')),
            new ConsultOption.Law(UntrustedText.manifest('Split the task\nnow'), new Signal('split-task'))
        ]), [
            consult(new RecordedConsult.CannotDecide(UntrustedText.agent('tie')))
        ])

        when:
        def head = DecisionNeededRender.head(asked, plane)

        then:
        head.contains('\nOptions:\nkeep it\nremove it\n' +
                "Options the pipeline's law offered the arbiter beside them:\n" +
                '- ' + plane.field(UntrustedText.manifest('Return the plan')) + ' (signal ' + plane.field(UntrustedText.manifest('plan-invalid')) + ')\n' +
                '- ' + plane.field(UntrustedText.manifest('Split the task\nnow')) + ' (signal ' + plane.field(UntrustedText.manifest('split-task')) + ')\n\nThe arbiter ')

        where:
        plane << ReportPlane.values()
    }

    // Scenario: pipeline/stage-engine / cannot-decide escalates with analysis
    def "UX2: a consult that could not decide puts the arbiter's analysis beside the question"() {
        given:
        def report = new EscalationReport.DecisionNeeded(QUESTION, ConsultOptions.ofGnome(OPTIONS), [
            consult(new RecordedConsult.CannotDecide(UntrustedText.agent('no rule covers it\nboth are valid')))
        ])

        expect:
        console(report) == ASKED + 'The arbiter claude@built-in was consulted and could not decide. Its analysis:\n' +
                'no rule covers it\nboth are valid'
    }

    def "UX2: a consult that could not be consulted names the failure, distinct from could not decide"() {
        given:
        def report = new EscalationReport.DecisionNeeded(QUESTION, ConsultOptions.ofGnome(OPTIONS), [
            consult(new RecordedConsult.CannotConsult(UntrustedText.factory('environment: after 3 tries: box gone')))
        ])

        expect:
        console(report) == ASKED + 'The arbiter claude@built-in could not be consulted:\nenvironment: after 3 tries: box gone'
    }

    def "a decided consult in a history renders the chosen option, each consult on its own line"() {
        given:
        def report = new EscalationReport.DecisionNeeded(QUESTION, ConsultOptions.ofGnome(OPTIONS), [
            consult(new RecordedConsult.Decided(new ConsultOption.Gnome(UntrustedText.agent('keep it')), null)),
            consult(new RecordedConsult.CannotDecide(UntrustedText.agent('tie')))
        ])

        expect:
        console(report) == ASKED + 'The arbiter claude@built-in chose:\nkeep it\n' +
                'The arbiter claude@built-in was consulted and could not decide. Its analysis:\ntie'
    }

    // Scenario: pipeline/decision-arbiter / Cap exhaustion parks
    def "FR6, UX2: a spent cap names the cap and attaches the consult history, one line per arbiter decision"() {
        given:
        def cap = new DecisionCapReached(2, [
            new Decision('keep it\n\nRationale: rule 1', 'plan', 'claude@built-in', AT, DecisionScope.TASK),
            new Decision('use v2', 'plan', 'claude@built-in', null, DecisionScope.TASK),
            new Decision('unattributed', 'plan', null, AT, DecisionScope.TASK)
        ])
        def report = new EscalationReport.DecisionNeeded(QUESTION, ConsultOptions.ofGnome(OPTIONS), [], cap)

        expect:
        console(report) == ASKED +
                "Decision cap exhausted: the stage's arbiter was consulted 2 times, its maxDecisions, and was not consulted" +
                ' again; a human decides.\n' +
                "Consult history, the arbiter's decisions in this stage:\n" +
                '  - by claude@built-in at 2026-12-07T10:00:00Z: keep it\\n\\nRationale: rule 1\n' +
                '  - by claude@built-in: use v2\n' +
                '  - at 2026-12-07T10:00:00Z: unattributed'
        DecisionNeededRender.historyShort(report) ==
                '\nConsult history: 3 decisions of the arbiter in this stage, not repeated here; the Decisions list and' +
                ' `gnomish status` carry every decision.'
    }

    def "a spent cap with no arbiter decision says the undecided consults are counted, not listed"() {
        given:
        def report = new EscalationReport.DecisionNeeded(QUESTION, ConsultOptions.ofGnome(OPTIONS), [], new DecisionCapReached(1, []))
        def history = '\nConsult history: no decision of the arbiter is recorded in this stage; a consult that could' +
                ' not decide is counted, not listed.'

        expect:
        DecisionNeededRender.history(report, ReportPlane.CONSOLE) == history
        DecisionNeededRender.historyShort(report) == history
    }

    def "no cap, no history and no short form"() {
        given:
        def report = new EscalationReport.DecisionNeeded(QUESTION, ConsultOptions.ofGnome(OPTIONS))

        expect:
        DecisionNeededRender.history(report, ReportPlane.COMMENT) == ''
        DecisionNeededRender.historyShort(report) == ''
    }

    def "NFR-S2: on the comment plane the analysis is a labeled fence and the arbiter's name stays on its line"() {
        given:
        def reason = UntrustedText.agent('@team look\n#12')
        def report = new EscalationReport.DecisionNeeded(QUESTION, ConsultOptions.ofGnome(OPTIONS), [
            new RecordedConsult('arb\nforged line', DecisionScope.TASK, AT, new RecordedConsult.CannotDecide(reason), [])
        ])

        when:
        def rendered = TerminalOutcomeRender.renderEscalation(report, ReportPlane.COMMENT)

        then:
        rendered.contains('The arbiter ' + ReportPlane.COMMENT.field(UntrustedText.branchDocument('arb\nforged line')) +
                ' was consulted and could not decide. Its analysis:\n' + reason.forComment())
        !rendered.readLines().contains('forged line')
    }
}
