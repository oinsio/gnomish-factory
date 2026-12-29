package com.github.oinsio.gnomish.status.json

import com.github.oinsio.gnomish.domain.engine.EscalationKind
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.status.LawReadings
import com.github.oinsio.gnomish.status.StatusReport
import com.github.oinsio.gnomish.status.StatusReportReferenceFixture
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * The identity spec of the {@link EscalationKind} row for the status document (design D7 of
 * fix-untruthful-operator-reports, as amended; D11 row 3): the {@code type} the real mapper writes
 * into {@code lastEscalation} is the owner's word, and the document's own discriminator reads it
 * back as the same kind. What the compiler cannot hold — a DTO subclass annotated with another
 * kind's constant — fails here. Kept beside {@code StatusReportJsonMapperSpec} rather than inside
 * it, which is past the file-size cap already.
 *
 * <p>FR8 of fix-untruthful-operator-reports.
 */
class StatusEscalationKindSpec extends Specification {

    def mapper = new StatusReportJsonMapper()
    def json = StatusJson.mapper()

    // FR8: one word per kind in the status document, the owner's, for every permitted kind
    def "the status document writes each kind's type as EscalationKind.word and reads it back as that kind"() {
        given:
        def samples = StatusReportReferenceFixture.referenceEscalations()

        expect: 'every permitted kind of EscalationReport is covered'
        samples*.class as Set == EscalationReport.permittedSubclasses as Set

        and:
        samples.each { report ->
            def written = json.readTree(mapper.serialize(reportWith(report))).get('lastEscalation')
            assert written.get('type').asText() == EscalationKind.word(report)
            def readBack = json.treeToValue(written, EscalationDto)
            assert readBack.class.simpleName == report.class.simpleName
        }
    }

    private static StatusReport reportWith(EscalationReport escalation) {
        def context = new TaskContext('task-1', UntrustedText.tracker('Title'), UntrustedText.tracker('Body'), [])
        def state = StartStates.at('implement')
        StatusReport.build(context, state, LawReadings.NOT_READ, escalation, null, [])
    }
}
