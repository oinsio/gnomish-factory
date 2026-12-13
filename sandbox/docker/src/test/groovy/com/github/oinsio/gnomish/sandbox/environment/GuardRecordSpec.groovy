package com.github.oinsio.gnomish.sandbox.environment

import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.START
import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.line
import static com.github.oinsio.gnomish.sandbox.environment.GuardRecordLines.parse

import spock.lang.Specification

/**
 * FR2, NFR-S1 of fix-egress-denial-channel (design D3): a line of the guard's record stream is a
 * record only when the whole line is one object of the fixed envelope and a known type; every other
 * line parses to nothing, which the reader drops and counts.
 */
class GuardRecordSpec extends Specification {

    def "FR2: every type token round-trips through its wire spelling"() {
        expect:
        GuardRecord.Type.fromWire(type.wire()) == Optional.of(type)

        where:
        type << GuardRecord.Type.values()
    }

    def "FR2: an unknown type token names no type"() {
        expect:
        GuardRecord.Type.fromWire(token).isEmpty()

        where:
        token << [
            '',
            'DENY',
            'allow',
            'self-check'
        ]
    }

    def "FR2: a line of every known type parses into the record of that type with its identity"() {
        when:
        def record = parse(line(type.wire())).orElseThrow()

        then:
        record.class == recordClass
        record.start() == START
        record.seq() == 7L

        where:
        type | recordClass
        GuardRecord.Type.DENY | GuardRecord.Deny
        GuardRecord.Type.SELF_CHECK | GuardRecord.SelfCheck
        GuardRecord.Type.OVERFLOW | GuardRecord.Overflow
    }

    // Scenario: sandbox/sandbox-egress / A record of an unknown type is dropped and counted
    def "FR2: a well-formed record of a type the reader does not know is dropped"() {
        expect:
        parse(line('allow', [host: 'evil.example.com'])).isEmpty()
        parse(line('deny', [type: null])).isEmpty()
        parse(line('deny', [type: 3])).isEmpty()
    }

    // Scenario: sandbox/sandbox-egress / A record text inside a longer line is not a record
    def "NFR-S1: a complete record text with anything before or after it is not a record"() {
        given:
        def record = line('deny')

        expect:
        parse(record).isPresent()
        parse(text.replace('R', record)).isEmpty()

        where:
        text << [
            'GET http://x/ R',
            'R trailing',
            ' R',
            'R ',
            'R\t',
            'R R',
            'R{}',
            '[R]',
            '127.0.0.1: R',
        ]
    }

    def "NFR-S1: a record with a duplicated key is refused, so no second value can override the first"() {
        given:
        def record = line('deny')
        def doubled = record[0..-2] + ',"type":"selfcheck"}'

        expect:
        parse(doubled).isEmpty()
    }

    def "FR2: an envelope field of the wrong shape drops the line"() {
        expect:
        parse(line('deny', override)).isEmpty()

        where:
        override << [
            [gnomish: null],
            [gnomish: 'Egress'],
            [gnomish: 1],
            [v: null],
            [v: 2],
            [v: 0],
            [v: '1'],
            [v: 1.5],
            [start: null],
            [start: START.toUpperCase()],
            [start: START[0..-2]],
            [start: START + '0'],
            [start: 'g' + START[1..-1]],
            [start: 12],
            [seq: null],
            [seq: 0],
            [seq: -1],
            [seq: '7'],
            [seq: 7.5],
            [seq: 18446744073709551616G],
        ]
    }

    def "FR2: a sequence number from one to the largest a long holds is accepted"() {
        expect:
        parse(line('deny', [seq: seq])).orElseThrow().seq() == seq

        where:
        seq << [1L, Long.MAX_VALUE]
    }

    def "FR2: a line that is no JSON object is dropped"() {
        expect:
        parse(text).isEmpty()

        where:
        text << [
            '',
            '{',
            '{}',
            '{"gnomish":"egress"',
            '{not json}',
            'plain text'
        ]
    }
}
