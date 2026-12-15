package com.github.oinsio.gnomish.sandbox.environment

import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.line
import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.parse

import spock.lang.Specification

/**
 * FR2, NFR-S1 of fix-egress-denial-channel (design D3, D6, D7): the fields of each record type —
 * a denial's finding shape (UX3 of add-sandbox-core), the self-check's host, the overflow count —
 * with every string capped and a denied path cut at its query.
 */
class GuardRecordFieldsSpec extends Specification {

    def "FR2: a denial or self-check without a host string is dropped"() {
        expect:
        parse(line(type, [host: host])).isEmpty()

        where:
        [type, host] << [
            ['deny', 'selfcheck'],
            [null, '', '   ', 42]
        ].combinations()
    }

    def "FR2: an overflow record needs a positive suppressed count"() {
        expect:
        parse(line('overflow', [suppressed: value])).isEmpty()

        where:
        value << [null, 0, -3, '4', 2.5]
    }

    def "D7: an overflow record carries the running suppressed count, from the first suppressed denial"() {
        expect:
        (parse(line('overflow', [suppressed: count])).orElseThrow() as GuardRecord.Overflow).suppressed() == count

        where:
        count << [1L, 1024L]
    }

    def "D6: a self-check record carries the denied host and no finding"() {
        expect:
        (parse(line('selfcheck')).orElseThrow() as GuardRecord.SelfCheck).host() == 'probe.invalid'
    }

    // Scenario: sandbox/sandbox-egress / A denied request is captured as a structured finding
    def "UX3: a plain-HTTP denial becomes a finding with destination, path, kind and method"() {
        when:
        def finding = (parse(line('deny')).orElseThrow() as GuardRecord.Deny).finding()

        then:
        finding.message() == 'egress denied: evil.example.com:80'
        finding.location() == 'evil.example.com:80/exfil'
        finding.details() == 'kind=http method=POST'
    }

    // Scenario: sandbox/sandbox-egress / A denied request is captured as a structured finding
    def "UX3: a CONNECT denial with no path or method names the destination and the default kind"() {
        when:
        def finding = (parse(line('deny', [kind: kind, method: null, path: null])).orElseThrow() as GuardRecord.Deny)
        .finding()

        then:
        finding.location() == 'evil.example.com:80'
        finding.details() == details

        where:
        kind || details
        'connect' || 'kind=connect'
        null || 'kind=connect'
    }

    def "UX3: a denial with no usable port names the host alone"() {
        expect:
        (parse(line('deny', [port: port, path: null])).orElseThrow() as GuardRecord.Deny).finding().location() ==
        'evil.example.com'

        where:
        port << [null, 'eighty']
    }

    // Scenario: sandbox/sandbox-egress / A denied request's query string never enters the finding
    def "NFR-S1: the denied path is cut at its query string"() {
        expect:
        (parse(line('deny', [path: path])).orElseThrow() as GuardRecord.Deny).finding().location() == location

        where:
        path || location
        '/upload?token=s3cret' || 'evil.example.com:80/upload'
        '?token=s3cret' || 'evil.example.com:80'
    }

    // NFR-S1 of fix-denial-report-attachment: a body the addon would never write is not read either;
    //     the finding is the three metadata fields, whatever else the record carries.
    def "NFR-S1: a field outside the record type's own fields never enters the finding"() {
        given:
        def payload = 'stolen-payload-0x5f3759df'

        when:
        def finding = (parse(line('deny', [body: payload, path: '/upload?token=' + payload])).orElseThrow() as GuardRecord.Deny)
        .finding()

        then:
        finding.location() == 'evil.example.com:80/upload'
        ![
            finding.message(),
            finding.location(),
            finding.details()
        ].any {
            it.contains(payload)
        }
    }

    def "NFR-S1: every string field is cut to the field cap"() {
        given:
        def big = 'a' * (DenialFieldCap.MAX_FIELD_LENGTH + 50)
        def capped = 'a' * DenialFieldCap.MAX_FIELD_LENGTH

        when:
        def deny = parse(line('deny', [host: big, port: null, path: '/' + big, method: big, kind: big])).orElseThrow()
        def self = parse(line('selfcheck', [host: big])).orElseThrow()

        then:
        deny.finding().message() == 'egress denied: ' + capped
        deny.finding().location() == capped + ('/' + big).take(DenialFieldCap.MAX_FIELD_LENGTH)
        deny.finding().details() == "kind=$capped method=$capped"
        self.host() == capped
    }

    // The reader's half only; the addon's rendering is pinned by GuardRecordWireIdentitySpec (D12).
    def "NFR-S1: a host or path holding a line break or a quote parses back from its encoded field"() {
        given:
        def record = line('deny', [host: 'evil"\nexample', path: '/a"b\nc'])

        expect:
        !record.contains('\n')
        (parse(record).orElseThrow() as GuardRecord.Deny).finding().location() == 'evil"\nexample:80/a"b\nc'
    }
}
