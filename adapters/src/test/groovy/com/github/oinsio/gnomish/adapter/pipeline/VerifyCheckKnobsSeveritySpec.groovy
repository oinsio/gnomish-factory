package com.github.oinsio.gnomish.adapter.pipeline

import com.github.oinsio.gnomish.domain.pipeline.ConfigError
import com.github.oinsio.gnomish.domain.pipeline.Severity
import spock.lang.Specification

/**
 * FR6 of harden-verification-integrity: the {@code severity} knob's parse — absent is the default,
 * a token is read through {@link Severity#fromWire}, and an unknown token is a located error that
 * still yields the default, so the caller's model stays non-null until the error discards it.
 */
class VerifyCheckKnobsSeveritySpec extends Specification {

    // FR6: each token reads as its constant and an absent one as the default, with no error
    def "FR6: the raw severity '#raw' parses to #expected"() {
        given:
        def errors = []

        expect:
        VerifyCheckKnobs.severity('m', 2, raw, errors) == expected
        errors.isEmpty()

        where:
        raw | expected
        null | Severity.BLOCKING
        'blocking' | Severity.BLOCKING
        'advisory' | Severity.ADVISORY
    }

    // FR6: an unknown token is located at its check and falls back to the default
    def "FR6: an unknown severity is a located error and parses to the default"() {
        given:
        def errors = []

        when:
        def parsed = VerifyCheckKnobs.severity('m', 2, 'Advisory', errors)

        then:
        parsed == Severity.DEFAULT
        errors == [
            new ConfigError('m', 'verify[2].severity', "unknown severity 'Advisory'; use 'blocking' or 'advisory'")
        ]
    }
}
