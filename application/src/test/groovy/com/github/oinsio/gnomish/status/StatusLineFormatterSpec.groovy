package com.github.oinsio.gnomish.status

import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.CheckResult
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import java.time.Instant
import spock.lang.Specification

/**
 * StatusLineFormatter (package-private): the individual line-formatting
 * helpers StatusTextRenderer assembles the full report from. Covers each
 * optional-field branch of {@code decisionLine} directly, since the renderer
 * spec only ever exercises the "both present" case, and the exact millisecond
 * total {@code checkHighlight} reports via {@code totalMillis}.
 *
 * <p>Implements FR10, UX2, D7 of add-manual-run.
 */
class StatusLineFormatterSpec extends Specification {

    private static final Instant STARTED = Instant.parse('2026-07-16T14:35:10Z')

    def "decisionLine with neither author nor stage renders only the body"() {
        given:
        def decision = new Decision('patch in place', null, null, null)

        expect:
        StatusLineFormatter.decisionLine(decision) == 'patch in place'
    }

    def "decisionLine with an author but no stage appends only the author suffix"() {
        given:
        def decision = new Decision('patch in place', null, 'operator', STARTED)

        expect:
        StatusLineFormatter.decisionLine(decision) == 'patch in place (by operator)'
    }

    def "decisionLine with a stage but no author appends only the stage suffix"() {
        given:
        def decision = new Decision('patch in place', 'plan', null, STARTED)

        expect:
        StatusLineFormatter.decisionLine(decision) == 'patch in place [stage: plan]'
    }

    def "decisionLine with both author and stage appends both suffixes in order"() {
        given:
        def decision = new Decision('patch in place', 'plan', 'operator', STARTED)

        expect:
        StatusLineFormatter.decisionLine(decision) == 'patch in place (by operator) [stage: plan]'
    }

    def "checkHighlight reports the exact summed millisecond total across all checks"() {
        given:
        def checks = [
            new CheckResult(new CheckRef(0, UntrustedText.manifest('builtin:files_exist')), new Verdict.Pass(null, []), Duration.ofMillis(120), Severity.BLOCKING),
            new CheckResult(new CheckRef(1, UntrustedText.manifest('command:./gradlew test')), new Verdict.Pass(null, []), Duration.ofMillis(380), Severity.BLOCKING)
        ]
        def record = AttemptRecords.of(0, AttemptRecord.Result.PASSED, STARTED, checks, ExecutorUsage.none(), [], Stop.none())

        expect:
        StatusLineFormatter.checkHighlight(record) == '2 checks passed, 500ms'
    }

    def "checkHighlight reports exactly 'no checks' when the round ran no checks at all"() {
        given:
        def record = AttemptRecords.of(0, AttemptRecord.Result.DECISION_NEEDED, STARTED, [], ExecutorUsage.none(), [], Stop.none())

        expect:
        StatusLineFormatter.checkHighlight(record) == 'no checks'
    }

    // UX1 of fix-denial-report-attachment: a denial reads as a line naming the destination it
    //     was refused, with the locator appended only when the finding actually carries one
    def "findingLine appends the locator only when the finding has one"() {
        expect:
        StatusLineFormatter.findingLine(new Finding(message, location, 'kind=http method=POST'), ReportPlane.CONSOLE) == line

        where:
        message | location | line
        'egress denied: paste.example.com' | 'paste.example.com:443/upload' |
                'egress denied: paste.example.com (paste.example.com:443/upload)'
        'egress denied: paste.example.com' | null |
                'egress denied: paste.example.com'
    }

    // FR6 of harden-logging-observability: the denial's message and locator are chosen by the
    //     gnome, so a crafted one must not be able to forge report rows of its own — the report
    //     block is assembled by joining these lines, and one finding stays one line.
    def "findingLine neutralizes untrusted finding text through the sanitizer choke point"() {
        given: 'a locator carrying a line break and a terminal escape'
        def esc = new String(Character.toChars(0x1B))
        def finding = new Finding(
                "egress denied${esc}[31m",
                'paste.example.com:443/upload\nfake: allowed',
                'kind=http method=POST')

        when:
        def line = StatusLineFormatter.findingLine(finding, ReportPlane.CONSOLE)

        then:
        !line.contains('\n')
        !line.contains(esc)
        line == 'egress denied (paste.example.com:443/upload\\nfake: allowed)'
    }

    // D6, D7 of type-untrusted-text: the same finding bound for a tracker comment keeps the
    //     funnel's one-line rule and gains the comment plane's mention break — a denied host the
    //     gnome chose must not ping a team from the published report.
    def "findingLine on the comment plane also breaks mentions and issue references"() {
        given: 'a denied destination crafted to read as a mention and an issue reference'
        def finding = new Finding('egress denied: @team', 'paste.example.com/#123\nfake: allowed', 'kind=http')

        when:
        def line = StatusLineFormatter.findingLine(finding, ReportPlane.COMMENT)

        then: 'one line still, and neither the mention nor the reference is live'
        !line.contains('\n')
        !line.contains('@team')
        !line.contains('#123')
        line == 'egress denied: @​team (paste.example.com/#​123\\nfake: allowed)'
    }
}
