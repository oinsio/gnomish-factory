package com.github.oinsio.gnomish.status.json

import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.CheckResult
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import spock.lang.Specification

/**
 * The status view's check {@code severity} (FR6, UX2 of harden-verification-integrity, design D8):
 * every {@link Severity} constant is written as its own token beside every verdict kind, and the
 * token reads back as the constant it was written from, iterated over {@code values()} (testing.md,
 * "Every wire vocabulary has a round-trip spec"), so {@code status --json} tells an advisory note
 * from a failure.
 */
class StatusCheckSeverityWireSpec extends Specification {

    // FR6, UX2: the status contract carries the severity the recorded result carries
    def "every severity reads back from the status check's token beside every verdict kind: #severity"() {
        given:
        def verdicts = [
            new Verdict.Pass(null, []),
            new Verdict.Fail([]),
            new Verdict.CannotVerify(UntrustedText.factory('r'), UntrustedText.factory('d'))
        ]

        expect:
        verdicts.collect {
            Severity.fromWire(AttemptMapper.toCheck(new CheckResult(
                    new CheckRef(0, UntrustedText.manifest('command:lint')), it, Duration.ZERO, severity, [])).severity()).get()
        } == [severity] * verdicts.size()

        where:
        severity << Severity.values()
    }
}
