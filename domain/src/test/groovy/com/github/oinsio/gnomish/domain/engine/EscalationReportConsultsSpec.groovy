package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * FR6 of add-decision-arbiter: a {@link EscalationReport.DecisionNeeded} carries the consult history
 * beside the gnome's question — empty when no arbiter was asked, copied and unmodifiable otherwise.
 */
class EscalationReportConsultsSpec extends Specification {

    static final UntrustedText QUESTION = UntrustedText.agent('Pick one?')
    static final RecordedConsult CANNOT = new RecordedConsult('claude', DecisionScope.TASK, Instant.parse('2026-12-07T10:00:00Z'),
    new RecordedConsult.CannotDecide(UntrustedText.agent('no rule')), [])

    // FR6: a request no arbiter was asked about carries no consult, and equals the history-less form
    def "FR6: the two-part form carries an empty consult history"() {
        expect:
        new EscalationReport.DecisionNeeded(QUESTION, ConsultOptions.ofGnome([])).consults().isEmpty()
        new EscalationReport.DecisionNeeded(QUESTION, ConsultOptions.ofGnome([])) == new EscalationReport.DecisionNeeded(QUESTION, ConsultOptions.ofGnome([]), [])
    }

    // FR6: the history is carried as given, copied from the source, and cannot be modified
    def "FR6: the consult history is copied from its source and unmodifiable"() {
        given:
        def source = [CANNOT]

        when:
        def report = new EscalationReport.DecisionNeeded(QUESTION, ConsultOptions.ofGnome([]), source)
        source << CANNOT

        then:
        report.consults() == [CANNOT]

        when:
        report.consults().add(CANNOT)

        then:
        thrown(UnsupportedOperationException)
    }
}
