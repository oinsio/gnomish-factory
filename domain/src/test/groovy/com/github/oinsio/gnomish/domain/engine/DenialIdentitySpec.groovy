package com.github.oinsio.gnomish.domain.engine

import spock.lang.Specification

/**
 * FR7 of fix-denial-attribution-durability: the identity a denial source assigns one event, and
 * the wrapper that carries it beside the finding without touching the shared {@link Finding} type.
 *
 * <p>Identity is what turns a lost read position from a doubled report into a clean merge, so a
 * blank component must fail loudly: an identity that names no source, or no event, matches nothing
 * and would silently degrade every merge into "keep everything".
 */
class DenialIdentitySpec extends Specification {

    // FR3 of fix-egress-denial-channel (D4): the guard start id paired with the record's sequence number
    def "FR3: an identity pairs the guard start with the record's own sequence number"() {
        given:
        def identity = new DenialIdentity('0123456789abcdef0123456789abcdef', '7')

        expect:
        identity.source() == '0123456789abcdef0123456789abcdef'
        identity.event() == '7'
    }

    // NFR-R2 of fix-egress-denial-channel (D4): both components are opaque, so an identity of the
    //     earlier shape — a container id with a daemon timestamp — is still an identity
    def "NFR-R2: an identity of the earlier shape is still a valid identity"() {
        given:
        def identity = new DenialIdentity('sha256:container-1', '2026-08-19T10:00:00.000000001Z')

        expect:
        identity.source() == 'sha256:container-1'
        identity.event() == '2026-08-19T10:00:00.000000001Z'
    }

    def "FR7: a blank component is refused rather than silently matching nothing"() {
        when:
        new DenialIdentity(source, event)

        then:
        def e = thrown(IllegalArgumentException)
        e.message == "DenialIdentity.${component} must not be blank"

        where:
        source | event || component
        '' | 'at' || 'source'
        '   ' | 'at' || 'source'
        'src' | '' || 'event'
        'src' | '  ' || 'event'
    }

    // FR7: "unknown, keep" — a denial no source stamped matches nothing on a merge, so it is
    //     attached rather than dropped (design D3: duplicates over silence)
    def "FR7: an unidentified denial carries the finding and no identity"() {
        given:
        def finding = new Finding('egress denied: evil.example.com:443', null, null)

        expect:
        Denial.unidentified(finding).finding() == finding
        Denial.unidentified(finding).identity() == null
    }

    // The shared Finding type is untouched (design D5): every report surface that shows denials
    // reads them through this projection, so identity cannot leak into status.json or the render
    // Scenario: sandbox/sandbox-egress / The identity stays out of status.json and the text render
    def "FR7: the findings projection drops the identity every report surface must not show"() {
        given:
        def first = new Finding('egress denied: a.example.com:443', null, null)
        def second = new Finding('egress denied: b.example.com:443', null, null)
        def denials = [
            new Denial(first, new DenialIdentity('src', '1')),
            Denial.unidentified(second)
        ]

        expect:
        Denial.findings(denials) == [first, second]
    }

    // Scenario: sandbox/sandbox-egress / Repeated denials to the same destination are counted, not collapsed
    def "FR7: two denials to one destination stay two events with distinct identities"() {
        given:
        def finding = new Finding('egress denied: evil.example.com:443', null, null)
        def first = new Denial(finding, new DenialIdentity('src', '1'))
        def second = new Denial(finding, new DenialIdentity('src', '2'))

        expect:
        first.finding() == second.finding()
        first != second
    }
}
