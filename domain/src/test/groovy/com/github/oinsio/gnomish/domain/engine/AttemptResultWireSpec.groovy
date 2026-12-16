package com.github.oinsio.gnomish.domain.engine

import spock.lang.Specification

/**
 * The attempt result's word has one owner (design D15 of fix-untruthful-operator-reports, D11 row
 * 6): every {@link AttemptRecord.Result} constant carries its word, every word reads back to its
 * constant, and a token outside the set reads as nothing, so the one reader decides what an unknown
 * token means. The five words are spelled here by hand as the record of the state file's persisted
 * format: they are never renamed.
 */
class AttemptResultWireSpec extends Specification {

    // FR3, D15: the words of the persisted format, spelled by hand
    def "FR3: the words are passed, qualityFailure, cannotVerify, decisionNeeded and budgetExhausted"() {
        expect:
        AttemptRecord.Result.values().collectEntries {
            [(it.name()): it.wire()]
        } == [
            PASSED: 'passed',
            QUALITY_FAILURE: 'qualityFailure',
            CANNOT_VERIFY: 'cannotVerify',
            DECISION_NEEDED: 'decisionNeeded',
            BUDGET_EXHAUSTED: 'budgetExhausted'
        ]
    }

    // FR3, D15: the round trip covers every constant, so a constant added on one side only fails here
    def "FR3: #result reads back from its own word"() {
        expect:
        AttemptRecord.Result.fromWire(result.wire()) == Optional.of(result)

        where:
        result << AttemptRecord.Result.values()
    }

    // FR3, D15: an unknown token, a constant's Java name and a differently cased word read as nothing
    def "FR3: the token '#token' names no result"() {
        expect:
        AttemptRecord.Result.fromWire(token) == Optional.empty()

        where:
        token << [
            '',
            'failed',
            'PASSED',
            'QualityFailure',
            'quality failure'
        ]
    }
}
