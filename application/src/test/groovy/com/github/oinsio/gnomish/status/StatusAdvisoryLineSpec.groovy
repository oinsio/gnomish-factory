package com.github.oinsio.gnomish.status

import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.CheckResult
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import java.time.Instant
import spock.lang.Specification

/**
 * An advisory check's result as the text report — the one the take publishes to the tracker — shows
 * it (FR6, UX2 of harden-verification-integrity): a note tagged {@code advisory}, distinct from a
 * failure, read from the severity the recorded result carries; and the round's highlight counting
 * advisory notes apart from passes and failures.
 */
class StatusAdvisoryLineSpec extends Specification {

    private static CheckResult check(String label, Verdict verdict, Severity severity, long millis = 5) {
        new CheckResult(new CheckRef(0, UntrustedText.manifest(label)), verdict, Duration.ofMillis(millis), severity, [])
    }

    private static AttemptRecord round(List<CheckResult> checks) {
        AttemptRecords.of(0, AttemptRecord.Result.PASSED, Instant.EPOCH, checks, ExecutorUsage.none(), [], Stop.none())
    }

    static final Verdict DOWN = new Verdict.CannotVerify(UntrustedText.factory('ci unreachable'), UntrustedText.factory('503'))

    // UX2: one advisory line per finding of an advisory fail, a bare failed line for one with none,
    //     an unavailable line for one that could not verify; blocking results and advisory passes
    //     render none
    def "an advisory note reads as a tagged line per finding, failed, or unavailable, on either plane"() {
        given:
        def record = round([
            check('command:lint', new Verdict.Fail([
                new Finding('w1', 'A.java:1', null),
                new Finding('w2', null, null)
            ]),
            Severity.ADVISORY),
            check('command:style', new Verdict.Fail([]), Severity.ADVISORY),
            check('external:sonar', DOWN, Severity.ADVISORY),
            check('command:fmt', new Verdict.Pass(null, [
                new Finding('note', null, null)
            ]), Severity.ADVISORY),
            check('command:test', new Verdict.Fail([
                new Finding('red', null, null)
            ]), Severity.BLOCKING),
        ])

        expect:
        StatusLineFormatter.checkLines(record, plane) == [
            'advisory: command:lint: w1 (A.java:1)',
            'advisory: command:lint: w2',
            'advisory: command:style failed',
            'advisory: external:sonar unavailable: ci unreachable',
        ]

        where:
        plane << ReportPlane.values()
    }

    // UX2: the highlight counts a failure only for a blocking check, and an advisory note apart
    def "the highlight of #why reads '#highlight'"() {
        expect:
        StatusLineFormatter.checkHighlight(round(checks)) == highlight

        where:
        why | checks || highlight
        'passes and an advisory fail' | [
            check('a', new Verdict.Pass(null, []), Severity.BLOCKING),
            check('b', new Verdict.Fail([]), Severity.ADVISORY)
        ] || '1 checks passed, 1 advisory, 10ms'
        'a blocking fail after an advisory one' | [
            check('a', DOWN, Severity.ADVISORY),
            check('b', new Verdict.Fail([]), Severity.BLOCKING)
        ] || '1/2 checks failed, 1 advisory, 10ms'
        'an advisory pass' | [
            check('a', new Verdict.Pass(null, []), Severity.ADVISORY)
        ] || '1 checks passed, 5ms'
    }

    // UX2: the full report shows the advisory lines under the round's summary line
    def "the full report hangs the advisory lines under the round"() {
        given:
        def report = new StatusReport('PROJ-1', UntrustedText.tracker('Fix'), UntrustedText.tracker('body'),
                new Position.PipelineEnd(), StageVisit.first(), LawReadings.NO_TRANSITIONS, 1, [
                    round([
                        check('command:lint', new Verdict.Fail([new Finding('w1', null, null)]), Severity.ADVISORY)
                    ])
                ], [], null, UsageSnapshot.EMPTY, null, null, [])

        expect:
        new StatusTextRenderer(ReportPlane.COMMENT).renderFull(report).contains(
                '  Round 0: passed (0 checks passed, 1 advisory, 5ms)\n    advisory: command:lint: w1\n')
    }
}
