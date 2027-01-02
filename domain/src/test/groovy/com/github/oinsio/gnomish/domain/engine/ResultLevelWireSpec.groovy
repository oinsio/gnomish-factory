package com.github.oinsio.gnomish.domain.engine

import spock.lang.Specification

/** The words of {@link ResultLevel}, which the state file records and the briefing prints (FR12, FR13 of add-signal-transitions). */
class ResultLevelWireSpec extends Specification {

    def "the level #level is spelled '#word' and read back from it"() {
        expect:
        level.wire() == word
        ResultLevel.fromWire(word) == Optional.of(level)

        where:
        level << ResultLevel.values().toList()
        word = [
            'none',
            'note',
            'warning',
            'error'
        ][level.ordinal()]
    }

    def "'#word' names no level"() {
        expect:
        ResultLevel.fromWire(word) == Optional.empty()

        where:
        word << [
            '',
            'ERROR',
            'error ',
            'fatal'
        ]
    }
}
