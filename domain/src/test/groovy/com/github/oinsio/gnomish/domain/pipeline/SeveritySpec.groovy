package com.github.oinsio.gnomish.domain.pipeline

import spock.lang.Specification

/**
 * Severity: a verify check's severity wire vocabulary (FR6 of harden-verification-integrity) —
 * every constant has one token, every token reads back to its constant, and a token outside the
 * set reads as nothing, so the reader reports it.
 */
class SeveritySpec extends Specification {

    // FR6: the round trip covers every constant, so a constant added on one side only fails here
    def "FR6: #severity reads back from its own wire token"() {
        expect:
        Severity.fromWire(severity.wire()) == Optional.of(severity)

        where:
        severity << Severity.values()
    }

    // FR6: the tokens are the words the manifest spells, blocking the default
    def "FR6: the wire tokens are blocking and advisory, and blocking is the default"() {
        expect:
        Severity.values()*.wire() == ['blocking', 'advisory']
        Severity.DEFAULT == Severity.BLOCKING
    }

    // FR6: an unknown token, a constant's Java name and a differently cased token read as nothing
    def "FR6: the token '#token' names no severity"() {
        expect:
        Severity.fromWire(token) == Optional.empty()

        where:
        token << [
            '',
            'note',
            'ADVISORY',
            'Blocking',
            'warning'
        ]
    }
}
