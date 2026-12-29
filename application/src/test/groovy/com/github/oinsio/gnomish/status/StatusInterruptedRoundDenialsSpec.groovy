package com.github.oinsio.gnomish.status

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.status.json.StatusReportJsonMapper
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * FR19, UX6 of fix-egress-denial-channel (design D16): the task's interrupted-round denials — the
 * denials of a round no record reports, appended to {@code task.json} by the denials commit — are
 * shown in both renders as a section of the task, the denials of a round that was not finished,
 * each without its identity and apart from every finished round's own denials. A task that holds
 * none shows no section for them: {@code StatusCheckDenialsSpec} pins that with the check half.
 */
class StatusInterruptedRoundDenialsSpec extends Specification {

    private static final Instant STARTED = Instant.parse('2026-07-16T14:35:10Z')

    private static final Finding INTERRUPTED = new Finding(
    'egress denied: paste.example.com:443', 'paste.example.com:443/upload', 'kind=http method=POST')

    private static final Finding ROUND_DENIAL = new Finding(
    'egress denied: mirror.example.org:443', 'mirror.example.org:443/x', 'kind=http method=GET')

    private static StatusReport report(List<Denial> roundDenials, List<Denial> interrupted) {
        def round = AttemptRecords.of(0, AttemptRecord.Result.QUALITY_FAILURE, STARTED, [],
        ExecutorUsage.none(), roundDenials, Stop.none())
        def state = StartStates.inFirstVisit(new Position.AtStage('implement'), 1, [round], UsageSnapshot.EMPTY, ExecutorVersions.none())
        def context = new TaskContext('t-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])
        StatusReport.build(context, state, LawReadings.NOT_READ, null, null, interrupted)
    }

    private static Map document(StatusReport report) {
        new ObjectMapper().readValue(new StatusReportJsonMapper().serialize(report), Map)
    }

    private static Denial identified(Finding finding, String event) {
        new Denial(finding, new DenialIdentity('fedcba9876543210fedcba9876543210', event))
    }

    // Scenario: observability/status-report / Interrupted-round denials are shown for the task
    def "FR19, UX6: the JSON carries the interrupted-round denials as a section of the task, without their identities"() {
        given: 'a task whose finished round refused one request, and whose record holds the denial of a round that died'
        def doc = document(report([identified(ROUND_DENIAL, '1')], [identified(INTERRUPTED, '7')]))

        expect: 'the section holds the destination in the finding shape, and nothing more'
        doc.interruptedRoundDenials == [
            [
                message: 'egress denied: paste.example.com:443',
                location: 'paste.example.com:443/upload',
                details: 'kind=http method=POST'
            ]
        ]

        and: 'the finished round keeps only its own denial'
        doc.currentStage.attempts.first().denials*.location == ['mirror.example.org:443/x']

        and: 'no identity reaches the document'
        !new StatusReportJsonMapper().serialize(report([], [identified(INTERRUPTED, '7')])).contains('fedcba9876543210')
    }

    // Scenario: observability/status-report / Interrupted-round denials are shown for the task
    def "FR19, UX6: the text render shows the interrupted-round denials under a heading of a round that was not finished"() {
        given:
        def text = new StatusTextRenderer().renderFull(report(
                        [identified(ROUND_DENIAL, '1')], [
                            identified(INTERRUPTED, '7'),
                            identified(INTERRUPTED, '8')
                        ]))

        expect: 'the heading follows the attempts, and each denial is one line in the one denial shape'
        def lines = text.readLines()
        def heading = lines.indexOf('Interrupted round (not finished):')
        heading> lines.findIndexOf { it.startsWith('Attempts:') }
        lines[heading + 1] == '  egress denial: egress denied: paste.example.com:443 (paste.example.com:443/upload)'
        lines[heading + 2] == lines[heading + 1]
        !lines[heading + 3].startsWith('  egress denial')

        and: "the finished round's denial stays under its round, and no identity is printed"
        lines.count {
            it == '    egress denial: egress denied: mirror.example.org:443 (mirror.example.org:443/x)'
        } == 1
        !text.contains('fedcba9876543210')
    }

    // NFR-S1: a gnome-chosen destination cannot rewrite the plane the section is read on.
    def "FR19: an interrupted-round denial is neutralized by the plane the report is bound for"() {
        given:
        def hostile = new Finding('egress denied: x\n### forged', 'x\u001b[31m/y', null)

        when:
        def text = new StatusTextRenderer().renderFull(report([], [identified(hostile, '1')]))

        then: 'the denial stays on its one line, with no raw control character'
        def line = text.readLines().find { it.startsWith('  egress denial: ') }
        line != null
        !text.contains('\n### forged')
        !text.contains('\u001b')
    }
}
