package com.github.oinsio.gnomish.status.json

import static com.github.oinsio.gnomish.status.StatusReportReferenceFixture.referenceReport

import com.fasterxml.jackson.databind.ObjectMapper
import spock.lang.Specification

/**
 * FR11 of add-manual-run (versioning policy); FR4 of fix-denial-report-attachment; FR2 of
 * fix-denial-attribution-durability; FR12 of make-checkpoint-gate-durable: fields added to contract
 * v1 after it was first defined — the attempt {@code denials}, the escalation {@code denials}, the
 * attempt {@code stop} — joined the document without moving its version. The pinned reference
 * document is the evidence: it carries every one of them, and it still says {@code 1}.
 */
class StatusReportAdditiveFieldSpec extends Specification {

    private static Map document(String json) {
        new ObjectMapper().readValue(json, Map)
    }

    // Scenario: observability/status-report / An additive field keeps the version
    def "FR11: the fields added under contract v1 are in the document, and the version is still 1"() {
        given: 'the committed reference document and the serializer\'s own output for its sample'
        def reference = document(getClass().getResourceAsStream('/status-report-v1.reference.json').getText('UTF-8'))
        def serialized = document(new StatusReportJsonMapper().serialize(referenceReport()))

        expect: 'the additive fields are part of the shape both carry'
        [reference, serialized].every { doc ->
            def attempt = doc.currentStage.attempts.first()
            attempt.containsKey('denials') && attempt.containsKey('stop') && attempt.containsKey('usage')
        }

        and: 'every check carries its severity (FR6 of harden-verification-integrity)'
        [reference, serialized].every { doc ->
            doc.currentStage.attempts.first().checks.every {
                it.severity == 'blocking'
            }
        }

        and: 'a check refused a request carries its denials, one refused nothing carries none (FR19 of fix-egress-denial-channel)'
        [reference, serialized].every { doc ->
            doc.currentStage.attempts.first().checks*.containsKey('denials') == [false, true]
        }

        and: 'a decision request whose consult was refused a request carries its consultDenials, a stop that is not one carries none (FR22 of fix-egress-denial-channel)'
        [reference, serialized].every { doc ->
            def stops = doc.currentStage.attempts*.stop
            stops*.type == ['none', 'decisionNeeded'] && stops*.containsKey('consultDenials') == [false, true]
        }

        and: 'the task carries its interrupted-round denials (FR19, UX6 of fix-egress-denial-channel)'
        [reference, serialized].every { doc ->
            doc.interruptedRoundDenials*.location == [
                'registry.npmjs.org:443/left-pad'
            ]
        }

        and: 'the current visit, the law and the transitions are there, and no pending signal at a stage (FR16 of add-signal-transitions)'
        [reference, serialized].every { doc ->
            doc.currentStage.visit.opening == 'signalled' && doc.law.type == 'atCommit' && doc.transitions.lifetime == 3 && !doc.containsKey('pendingSignal')
        }

        and: 'and neither document moved off version 1 to carry them'
        reference.version == 1
        serialized.version == 1
    }
}
