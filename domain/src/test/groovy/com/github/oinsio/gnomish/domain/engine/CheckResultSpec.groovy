package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import spock.lang.Specification

/**
 * CheckResult: the outcome of running one verify check — which check
 * ({@code checkRef}), its {@code verdict}, and the wall {@code duration} it took.
 * Implements FR4 of add-stage-engine.
 */
class CheckResultSpec extends Specification {

    // FR4: CheckResult exposes checkRef, verdict and duration as constructed
    def "exposes checkRef, verdict and duration as constructed"() {
        given: 'a check reference and a verdict'
        def ref = new CheckRef(0, UntrustedText.manifest('builtin:files_exist'))
        def verdict = new Verdict.Pass(null, [])
        def duration = Duration.ofMillis(250)

        when: 'a CheckResult is created'
        def result = new CheckResult(ref, verdict, duration, Severity.BLOCKING, [])

        then: 'all three components are exposed exactly as constructed'
        result.checkRef() == ref
        result.verdict() == verdict
        result.duration() == duration
    }

    // FR4: a result works with each Verdict variant
    def "carries any Verdict variant"() {
        given: 'a check reference'
        def ref = new CheckRef(1, UntrustedText.manifest('command:make'))

        when: 'a CheckResult is created with the verdict'
        def result = new CheckResult(ref, verdict, Duration.ofSeconds(1), Severity.BLOCKING, [])

        then: 'the verdict is carried through'
        result.verdict() == verdict

        where:
        verdict << [
            new Verdict.Pass(null, []),
            new Verdict.Fail([
                new Finding('boom', null, null)
            ]),
            new Verdict.CannotVerify(UntrustedText.subprocess('binary not found'), UntrustedText.subprocess('')),
        ]
    }

    // FR4: a zero duration is valid — a check may take no measurable time
    def "accepts a zero duration"() {
        when: 'a CheckResult is created with a zero duration'
        def result = new CheckResult(new CheckRef(0, UntrustedText.manifest('builtin:x')), new Verdict.Pass(null, []), Duration.ZERO, Severity.BLOCKING, [])

        then: 'the zero duration is exposed as constructed'
        result.duration() == Duration.ZERO
    }

    // FR4: a duration cannot be negative — a negative duration is rejected
    def "rejects a negative duration with the component named"() {
        when: 'a CheckResult is created with a negative duration'
        new CheckResult(new CheckRef(0, UntrustedText.manifest('builtin:x')), new Verdict.Pass(null, []), negative, Severity.BLOCKING, [])

        then: 'construction fails and the message names the duration'
        def failure = thrown(IllegalArgumentException)
        failure.message.contains('CheckResult.duration')

        where:
        negative << [
            Duration.ofMillis(-1),
            Duration.ofSeconds(-10)
        ]
    }

    // FR4: CheckResult is inert value data compared by content
    def "is value-equal by content"() {
        given: 'two results built from equal components'
        def ref = new CheckRef(0, UntrustedText.manifest('builtin:x'))

        expect: 'they are equal'
        new CheckResult(ref, new Verdict.Pass(null, []), Duration.ofMillis(5), Severity.BLOCKING, []) ==
        new CheckResult(ref, new Verdict.Pass(null, []), Duration.ofMillis(5), Severity.BLOCKING, [])

        and: 'a differing duration makes them unequal'
        new CheckResult(ref, new Verdict.Pass(null, []), Duration.ofMillis(5), Severity.BLOCKING, []) !=
        new CheckResult(ref, new Verdict.Pass(null, []), Duration.ofMillis(6), Severity.BLOCKING, [])
    }

    // FR6 of harden-verification-integrity: only a blocking non-pass fails the stage; an advisory
    //     non-pass is a note; a pass is neither, whatever its severity
    def "a #severity #verdictName result fails the stage: #fails, is an advisory note: #note"() {
        given:
        def result = new CheckResult(new CheckRef(0, UntrustedText.manifest('command:lint')), verdict, Duration.ZERO, severity, [])

        expect:
        result.failsStage() == fails
        result.advisoryNote() == note

        where:
        severity | verdictName | verdict || fails | note
        Severity.BLOCKING | 'pass' | new Verdict.Pass(null, []) || false | false
        Severity.BLOCKING | 'fail' | new Verdict.Fail([]) || true | false
        Severity.BLOCKING | 'cannotVerify' | new Verdict.CannotVerify(UntrustedText.factory('r'), UntrustedText.factory('d')) || true | false
        Severity.ADVISORY | 'pass' | new Verdict.Pass(null, []) || false | false
        Severity.ADVISORY | 'fail' | new Verdict.Fail([]) || false | true
        Severity.ADVISORY | 'cannotVerify' | new Verdict.CannotVerify(UntrustedText.factory('r'), UntrustedText.factory('d')) || false | true
    }

    // FR15 of fix-egress-denial-channel: the denials are held as an unmodifiable copy, and a denial
    //     changes neither the gating nor the advisory note
    def "a result keeps its denials as an unmodifiable copy and gates as it would without them"() {
        given:
        def denial = new Denial(new Finding('egress denied: x.example', null, null), new DenialIdentity('guard', '1'))
        def denials = [denial]
        def fail = new Verdict.Fail([])
        def ref = new CheckRef(0, UntrustedText.manifest('command:lint'))
        def result = new CheckResult(ref, fail, Duration.ZERO, Severity.BLOCKING, denials)

        when:
        denials.clear()

        then:
        result.denials() == [denial]
        result.failsStage() == new CheckResult(ref, fail, Duration.ZERO, Severity.BLOCKING, []).failsStage()

        when:
        result.denials().add(denial)

        then:
        thrown(UnsupportedOperationException)
    }
}
