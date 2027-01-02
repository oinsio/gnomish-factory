package com.github.oinsio.gnomish.status

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.CheckResult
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
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.status.json.StatusReportJsonMapper
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import java.time.Instant
import spock.lang.Specification

/**
 * FR19, UX5 of fix-egress-denial-channel: a check's denials are shown under that check in both
 * renders, apart from the round's own denials, each without its identity; a check refused nothing,
 * in a task whose record holds no interrupted-round denial (UX6), shows no section for either in
 * either render.
 */
class StatusCheckDenialsSpec extends Specification {

    private static final Instant STARTED = Instant.parse('2026-07-16T14:35:10Z')

    private static final Finding CHECK_DENIAL = new Finding(
    'egress denied: paste.example.com:443', 'paste.example.com:443/upload', 'kind=http method=POST')

    private static final Finding ROUND_DENIAL = new Finding(
    'egress denied: mirror.example.org:443', 'mirror.example.org:443/x', 'kind=http method=GET')

    private static CheckResult check(int index, String label, Verdict verdict, List<Denial> denials) {
        new CheckResult(new CheckRef(index, UntrustedText.manifest(label)), verdict, Duration.ofMillis(5), Severity.BLOCKING, denials)
    }

    private static StatusReport report(List<CheckResult> checks, List<Denial> roundDenials) {
        def round = AttemptRecords.of(0, AttemptRecord.Result.QUALITY_FAILURE, STARTED, checks,
                ExecutorUsage.none(), roundDenials, Stop.none())
        def state = StartStates.inFirstVisit(new Position.AtStage('implement'), 1, [round], UsageSnapshot.EMPTY, ExecutorVersions.none())
        def context = new TaskContext('t-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])
        StatusReport.build(context, state, LawReadings.NOT_READ, null, null, [])
    }

    private static Map document(StatusReport report) {
        new ObjectMapper().readValue(new StatusReportJsonMapper().serialize(report), Map)
    }

    private static Denial identified(Finding finding) {
        new Denial(finding, new DenialIdentity('guard-start-7', '42'))
    }

    // Scenario: observability/status-report / A check's denial is shown under the check
    def "FR19: the JSON carries a check's denial under that check, without its identity, apart from the round's"() {
        given: 'a failing check refused one request, a passing one refused nothing, and the round refused another'
        def denied = check(1, 'command:./gradlew test', new Verdict.Fail([]), [identified(CHECK_DENIAL)])
        def quiet = check(0, 'builtin:files_exist', new Verdict.Pass(null, []), [])
        def doc = document(report([quiet, denied], [identified(ROUND_DENIAL)]))

        when:
        def attempt = doc.currentStage.attempts.first()

        then: 'the check that was refused carries the destination in the finding shape, and nothing more'
        attempt.checks[1].denials == [
            [
                message: 'egress denied: paste.example.com:443',
                location: 'paste.example.com:443/upload',
                details: 'kind=http method=POST']
        ]

        and: 'the round keeps its own denial, and only its own'
        attempt.denials*.location == ['mirror.example.org:443/x']

        and: 'no identity reaches the document'
        !new StatusReportJsonMapper().serialize(report([quiet, denied], [identified(ROUND_DENIAL)])).contains('guard-start-7')
    }

    // FR19: every verdict kind carries its check's denials, so a refusal shows whatever the verdict
    def "FR19: a #verdict.class.simpleName check carries its denial in the JSON"() {
        when:
        def attempt = document(report([
            check(0, 'command:lint', verdict, [identified(CHECK_DENIAL)])
        ], [])).currentStage.attempts.first()

        then:
        attempt.checks.first().denials*.location == [
            'paste.example.com:443/upload'
        ]

        where:
        verdict << [
            new Verdict.Pass(null, []),
            new Verdict.Fail([]),
            new Verdict.CannotVerify(UntrustedText.factory('r'), UntrustedText.factory('d'))
        ]
    }

    // Scenario: observability/status-report / A check's denial is shown under the check
    def "UX5: the text render shows a check's denial under the check's own name, apart from the round's"() {
        given:
        def denied = check(1, 'command:./gradlew test', new Verdict.Fail([]), [identified(CHECK_DENIAL)])
        def quiet = check(0, 'builtin:files_exist', new Verdict.Pass(null, []), [])

        when:
        def text = new StatusTextRenderer().renderFull(report([quiet, denied], [identified(ROUND_DENIAL)]))

        then: 'the check names its refusal through the one denial line'
        text.contains('    command:./gradlew test: egress denial: egress denied: paste.example.com:443 (paste.example.com:443/upload)\n')

        and: 'the round\'s own denial keeps its line, unlabelled'
        text.contains('    egress denial: egress denied: mirror.example.org:443 (mirror.example.org:443/x)\n')

        and: 'a check refused nothing has no line, and no identity is printed'
        !text.contains('builtin:files_exist')
        !text.contains('guard-start-7')
    }

    // UX5: the same render serves the tracker report's round listing, through the comment plane
    def "the tracker plane shows a check's denial under the check too"() {
        given:
        def denied = check(0, 'command:lint', new Verdict.Pass(null, []), [
            Denial.unidentified(CHECK_DENIAL)
        ])

        expect:
        StatusLineFormatter.roundDetailLines(report([denied], []).attempts().first(), ReportPlane.COMMENT) ==
        [
            'command:lint: egress denial: egress denied: paste.example.com:443 (paste.example.com:443/upload)'
        ]
    }

    // Scenario: observability/status-report / A task with neither shows neither
    def "FR19: checks refused nothing and a task with no interrupted-round denial show no denials section in either render"() {
        given: 'no check holds a denial, and the task record holds no interrupted-round denial'
        def report = report([
            check(0, 'builtin:files_exist', new Verdict.Pass(null, []), []),
            check(1, 'command:./gradlew test', new Verdict.Fail([CHECK_DENIAL]), [])
        ], [])

        when:
        def doc = document(report)
        def attempt = doc.currentStage.attempts.first()
        def text = new StatusTextRenderer().renderFull(report)

        then: 'no check carries a denials field, and the task carries no interrupted-round section'
        attempt.checks.every { !it.containsKey('denials') }
        !doc.containsKey('interruptedRoundDenials')

        and: 'the text render has no denial line and no interrupted-round heading at all'
        !text.contains('egress denial')
        !text.contains('Interrupted round')
    }
}
