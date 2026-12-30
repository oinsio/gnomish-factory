package com.github.oinsio.gnomish.app.port.check

import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.FindingFingerprint
import com.github.oinsio.gnomish.domain.engine.ResultLevel
import com.github.oinsio.gnomish.domain.engine.VerdictAnswer
import com.github.oinsio.gnomish.executorcontract.Answer
import com.github.oinsio.gnomish.executorcontract.SarifLevel
import com.github.oinsio.gnomish.executorcontract.SarifResult
import com.github.oinsio.gnomish.executorcontract.SarifRun
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR5, FR6, FR7 of migrate-verify-to-executor-contract (design D18, D19, D23): the one reading of a
 * SARIF result onto the engine's verdict answer — every level to the engine level of its name, the
 * location as the URI with its start line, and the result's own details as the finding's details, the
 * message unchanged, with the fingerprint of its rule and place (FR13 of add-signal-transitions) — and of a verdict answer's run URL, the first run's that carries one.
 */
class SarifResultReadingSpec extends Specification {

    def "FR7: a #level result reads as the engine's level of its name"() {
        expect:
        SarifResultReading.toDomain(new SarifResult(null, level, UntrustedText.subprocess('m'), null, null, Optional.empty(), null)) ==
                new VerdictAnswer.Result(ResultLevel.valueOf(level.name()), new Finding('m', null, null), Optional.empty())

        where:
        level << SarifLevel.values()
    }

    def "FR5: the location is the URI, with its start line when the result names one"() {
        expect:
        SarifResultReading.toDomain(new SarifResult(null, SarifLevel.ERROR, UntrustedText.subprocess('m'),
                uri == null ? null : UntrustedText.subprocess(uri), line, Optional.empty(), null)).finding().location() == location

        where:
        uri | line || location
        'src/A.java' | 3 || 'src/A.java:3'
        'src/A.java' | null || 'src/A.java'
        null | 3 || null
    }

    def "FR5: a result's properties.details become the finding's details, its message unchanged"() {
        expect:
        SarifResultReading.toDomain(new SarifResult(UntrustedText.subprocess('r1'), SarifLevel.ERROR,
                UntrustedText.subprocess('build red'), null, null, Optional.empty(), UntrustedText.subprocess('last lines'))) ==
                new VerdictAnswer.Result(ResultLevel.ERROR, new Finding('build red', null, 'last lines'), FindingFingerprint.of(Optional.of('r1'), Optional.empty(), Optional.empty()))
    }

    // D10 of add-signal-transitions: the artifact is the URI, never the finding's location, which has the line
    def "FR13: a result's fingerprint is the one of its rule, its URI without the line, and its symbol: #why"() {
        when:
        def read = SarifResultReading.toDomain(new SarifResult(text(rule), SarifLevel.ERROR, UntrustedText.subprocess('m'),
                text(uri), line, Optional.ofNullable(text(symbol)), null))

        then:
        read.fingerprint() == FindingFingerprint.of(Optional.ofNullable(rule), Optional.ofNullable(uri), Optional.ofNullable(symbol))
        read.fingerprint().isPresent() == (rule != null)

        where:
        why | rule | uri | line | symbol
        'all three' | 'r' | 'src/A.java' | 3 | 'A.load'
        'another line' | 'r' | 'src/A.java' | 9 | 'A.load'
        'a rule alone' | 'r' | null | null | null
        'a file alone beside the rule' | 'r' | 'src/A.java' | null | null
        'a symbol alone beside the rule' | 'r' | null | null | 'A.load'
        'no rule' | null | 'src/A.java' | 3 | 'A.load'
    }

    private static UntrustedText text(String written) {
        written == null ? null : UntrustedText.subprocess(written)
    }

    def "FR6: a verdict answer's run URL is the first run's, in the order written, that carries one: #why"() {
        given:
        def verdict = new Answer.Verdict(urls.collect {
            new SarifRun(UntrustedText.subprocess('ci'), [], it == null ? null : UntrustedText.subprocess(it))
        })

        expect:
        SarifResultReading.runUrl(verdict) == expected

        where:
        why | urls || expected
        'no run' | [] || null
        'no run carries one' | [null, null] || null
        'the first carries one' | [
            'https://ci/1',
            'https://ci/2'
        ] || 'https://ci/1'
        'a later run carries one' | [
            null,
            'https://ci/2',
            'https://ci/3'
        ] || 'https://ci/2'
    }
}
