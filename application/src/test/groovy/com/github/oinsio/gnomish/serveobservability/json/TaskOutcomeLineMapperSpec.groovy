package com.github.oinsio.gnomish.serveobservability.json

import static com.github.oinsio.gnomish.serveobservability.json.LedgerJsonMapperSpec.deliveredLine
import static com.github.oinsio.gnomish.serveobservability.json.LedgerJsonMapperSpec.lineWithOutcome

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.serveobservability.TaskOutcome
import spock.lang.Specification

/**
 * {@link LedgerJsonMapper}'s {@code taskOutcome} line: each figure under the name of its scope
 * ({@code stageAttempts}, the pickup's and the task's rounds and tokens by model), and neither of
 * the retired {@code attemptsUsed} and {@code tokensByModel}. The rest of the v1 contract, the
 * reference anchor included, is {@link LedgerJsonMapperSpec}'s.
 *
 * <p>FR6 of fix-untruthful-operator-reports.
 */
class TaskOutcomeLineMapperSpec extends Specification {

    def mapper = new LedgerJsonMapper()

    // FR6 of fix-untruthful-operator-reports: each figure is written under the name of its scope
    def "taskOutcome carries taskId, stageAttempts, timestamps, wallMillis, and the pickup's and the task's rounds and tokens"() {
        given:
        def dto = mapper.toDto(deliveredLine())

        expect:
        dto.taskId() == "task-100"
        dto.stageAttempts() == 2
        dto.startedAt() == "2026-08-02T20:00:00Z"
        dto.finishedAt() == "2026-08-02T20:05:30Z"
        dto.wallMillis() == 330000L
        dto.pickupRounds() == 2
        dto.pickupTokensByModel() == ["claude-sonnet-5": new TokenUsageDto(1000, 200, 50, 10)]
        dto.taskRounds() == 5
        dto.taskTokensByModel() == ["claude-sonnet-5": new TokenUsageDto(3000, 600, 50, 10)]
    }

    // FR6 of fix-untruthful-operator-reports: the serialized line holds the five scoped fields and
    //     neither retired one, for every outcome
    // Scenario: observability/serve-observability / The retired fields are not written
    def "a serialized #outcome taskOutcome line names stageAttempts and the four usage fields, never attemptsUsed or tokensByModel"() {
        when:
        def json = new ObjectMapper().readTree(mapper.serialize(lineWithOutcome(outcome)))

        then:
        [
            'stageAttempts',
            'pickupRounds',
            'pickupTokensByModel',
            'taskRounds',
            'taskTokensByModel'
        ].every {
            json.has(it)
        }
        !json.has('attemptsUsed')
        !json.has('tokensByModel')

        where:
        outcome << TaskOutcome.values()
    }
}
