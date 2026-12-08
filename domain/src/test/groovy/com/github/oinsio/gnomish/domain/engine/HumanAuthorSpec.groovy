package com.github.oinsio.gnomish.domain.engine

import java.time.Instant
import spock.lang.Specification

/**
 * {@link HumanAuthor}, the one owner of the two human author tokens and of the judgement "an arbiter
 * wrote this record" (FR8, FR9 of add-decision-arbiter; design D9 as amended 2026-12-07, point (d)).
 */
class HumanAuthorSpec extends Specification {

    // FR9: the tokens a human's decision is recorded under, as the branch document carries them
    def "FR9: #author is recorded as '#token'"() {
        expect:
        author.token() == token

        where:
        author || token
        HumanAuthor.TRACKER || 'tracker'
        HumanAuthor.OPERATOR || 'operator'
    }

    // FR8, FR9: the reserved names are exactly the two tokens, spelled as recorded
    def "FR9: '#name' is a human author's token: #reserved"() {
        expect:
        HumanAuthor.isToken(name) == reserved

        where:
        name || reserved
        'tracker' || true
        'operator' || true
        'Tracker' || false
        'claude' || false
        '' || false
    }

    // FR8, D9 (d): present and neither token is an arbiter's; a record with no author is a human's
    def "FR8: a decision authored #label is an arbiter's: #arbiters"() {
        given:
        def decision = new Decision('keep it', 'build', author, Instant.EPOCH, DecisionScope.TASK)

        expect:
        HumanAuthor.arbiterWrote(decision) == arbiters

        where:
        label | author || arbiters
        'by a registry name' | 'opus' || true
        'tracker' | 'tracker' || false
        'operator' | 'operator' || false
        'by nobody (an old record)' | null || false
    }
}
