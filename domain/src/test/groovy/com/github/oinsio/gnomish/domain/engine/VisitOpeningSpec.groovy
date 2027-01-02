package com.github.oinsio.gnomish.domain.engine

import spock.lang.Specification

/**
 * The words of {@link VisitOpening}, which the state file persists and the status report publishes
 * (FR16 of add-signal-transitions): every opening comes back from its word, and an unknown word
 * names none.
 */
class VisitOpeningSpec extends Specification {

    def "the opening #opening survives its word"() {
        expect:
        VisitOpening.fromWire(opening.wire()) == Optional.of(opening)

        where:
        opening << VisitOpening.values().toList()
    }

    def "the words are the published ones"() {
        expect:
        VisitOpening.values()*.wire() == [
            'started',
            'advanced',
            'approved',
            'decided',
            'resumed',
            'signalled'
        ]
    }

    def "the word '#word' names no opening"() {
        expect:
        VisitOpening.fromWire(word).isEmpty()

        where:
        word << [
            '',
            'Signalled',
            'SIGNALLED',
            'merged'
        ]
    }
}
