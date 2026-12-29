package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.domain.engine.ConsultOption
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedConsult
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.status.ReportPlane
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * FR20, UX7 of fix-egress-denial-channel (design D20, D15): a consult's denials ride its record and
 * are rendered by no reader of the escalation it raises — the tracker's park comment ({@link
 * EscalationParkComment}, over {@link DecisionNeededRender}), the console's stop render and the
 * status case sentence are what they would be without them, and name no denied destination.
 */
class ConsultDenialsRenderSpec extends Specification {

    private static final Instant AT = Instant.parse('2026-12-13T10:00:00Z')
    private static final Denial REFUSED = new Denial(new Finding('egress denied: pypi.org:443', 'pypi.org:443/simple', null),
    new DenialIdentity('start-1', '1'))
    private static final List<Decision> DECISIONS = [
        new Decision('use postgres', 'plan', 'claude@built-in', AT, DecisionScope.TASK)
    ]

    private static EscalationReport.DecisionNeeded asked(RecordedConsult.Outcome outcome, List<Denial> denials) {
        new EscalationReport.DecisionNeeded(UntrustedText.agent('Which approach?'), ConsultOptions.ofGnome([
            UntrustedText.agent('A'),
            UntrustedText.agent('B')
        ]), [
            new RecordedConsult('claude@built-in', DecisionScope.TASK, AT, outcome, denials)
        ])
    }

    // Scenario: sandbox/sandbox-egress / A consult's denial changes no decision
    def "FR20: a #outcome.class.simpleName consult's denial changes neither the tracker's comment nor the console's or the status's text"() {
        given:
        def refused = asked(outcome, [REFUSED])
        def bare = asked(outcome, [])

        expect: "the tracker's park comment"
        EscalationParkComment.compose(refused, new Position.AtStage('build'), RuleFreeLaw.DEFINITION, DECISIONS, '') == EscalationParkComment.compose(bare, new Position.AtStage('build'), RuleFreeLaw.DEFINITION, DECISIONS, '')
        !EscalationParkComment.compose(refused, new Position.AtStage('build'), RuleFreeLaw.DEFINITION, DECISIONS, '').contains('pypi.org')

        and: 'the stop render and the status case on every plane'
        ReportPlane.values().every { plane ->
            TerminalOutcomeRender.renderEscalation(refused, plane) == TerminalOutcomeRender.renderEscalation(bare, plane)
            && DecisionNeededRender.caseSentence(refused, plane) == DecisionNeededRender.caseSentence(bare, plane)
            && !TerminalOutcomeRender.renderEscalation(refused, plane).contains('pypi.org')
        }

        where:
        outcome << [
            new RecordedConsult.CannotDecide(UntrustedText.agent('no rule covers it')),
            new RecordedConsult.CannotConsult(UntrustedText.factory('environment: box not created')),
            new RecordedConsult.Decided(new ConsultOption.Gnome(UntrustedText.agent('A')), null)
        ]
    }
}
