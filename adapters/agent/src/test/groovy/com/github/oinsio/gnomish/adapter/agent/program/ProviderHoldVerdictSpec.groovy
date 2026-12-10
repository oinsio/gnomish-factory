package com.github.oinsio.gnomish.adapter.agent.program

import com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.EngineEvent
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * FR4, G1, G2, NFR-R3 of add-subscription-limit-gate (design D3): a provider hold is not a verdict. A
 * hold in any role — a stage round, a judge check, a consult — leaves the run as the {@link
 * ProviderHoldRefusal} the one mapping raised; nothing is recorded — no attempt burned, no cannot-verify,
 * no decision spent, nothing escalated or parked — and the next pickup, from the state the hold left,
 * runs the same round under the same attempt number. The fixture is {@link ProviderHoldVerdictSpecBase}.
 */
class ProviderHoldVerdictSpec extends ProviderHoldVerdictSpecBase {

    // Scenario: pipeline/stage-engine / A stage round on a quota hold burns no attempt
    def "FR4: a stage round on a quota hold leaves the run as the refusal, no attempt burned and nothing escalated"() {
        given:
        stages.answers << hold()

        when:
        pickup(pipeline(3), TaskState.atStageStart('build'))

        then: 'the run ends on the provider-hold refusal'
        def refused = thrown(ProviderHoldRefusal)
        refused.reason() == InfrastructureReason.QUOTA

        and: 'nothing is recorded, nothing finishes, no check runs'
        persistence.entries.isEmpty()
        nothingEnded()
        checks.attempts.isEmpty()
    }

    // Scenario: pipeline/stage-engine / A judge check on a quota hold records no cannot-verify
    def "FR4: a judge check on a quota hold records no cannot-verify, and the next pickup verifies the same attempt again"() {
        given:
        stages.answers.addAll([completed(), completed()])
        checks.answers.addAll([hold(), passed()])

        when: 'the round completes and its judge is held'
        pickup(pipeline(3), TaskState.atStageStart('build'))

        then: 'the run ends on the refusal, and the round carries no cannot-verify: nothing is recorded'
        thrown(ProviderHoldRefusal)
        persistence.entries.isEmpty()
        nothingEnded()

        when: 'the next pickup, from the state the hold left'
        def outcome = pickup(pipeline(3), TaskState.atStageStart('build'))

        then: 'the judge verifies attempt 0 again, and its pass is the round recorded'
        checks.attempts == [0, 0]
        outcome instanceof TaskOutcome.Completed
        with(persistence.entries.last().state.attempts()) {
            size() == 1
            it[0].round() == 0
            it[0].result() == AttemptRecord.Result.PASSED
        }
    }

    // Scenario: pipeline/stage-engine / A consult on a quota hold spends no decision budget
    def "FR4: a consult on a quota hold spends no decision budget and parks nothing"() {
        given: 'the stage round asks a question; the arbiter is held'
        def asking = [
            execute: { StageExecutor.Request request ->
                ExecutionResult.decisionNeeded(UntrustedText.agent('Keep the old endpoint?'),
                [
                    UntrustedText.agent('keep it'),
                    UntrustedText.agent('remove it')
                ],
                ExecutorUsage.none(), new ToolTrace(new AttemptKey('TASK-1', 'build', request.attempt()), []), [])
            }
        ] as StageExecutor
        arbiter.answers << hold()

        when:
        pickup(pipeline(3, DECISIONS), TaskState.atStageStart('build'), asking)

        then: 'the run ends on the refusal, the consult recorded nowhere: the decision count stays 0'
        def refused = thrown(ProviderHoldRefusal)
        refused.executor() == 'arbiter'
        persistence.entries.isEmpty()
        arbiter.recorded.isEmpty()

        and: 'the task is not parked: no outcome, no consult event'
        nothingEnded()
        listener.events.findAll {
            it instanceof EngineEvent.ArbiterConsulted
        }.isEmpty()
    }

    // Scenario: pipeline/stage-engine / A credit hold ends the run the same way
    def "FR4: a stage round on a credit hold leaves the run as the refusal, no attempt burned"() {
        given:
        stages.answers << hold(InfrastructureReason.CREDIT)

        when:
        pickup(pipeline(3), TaskState.atStageStart('build'))

        then:
        def refused = thrown(ProviderHoldRefusal)
        refused.reason() == InfrastructureReason.CREDIT
        persistence.entries.isEmpty()
        nothingEnded()
    }

    // Scenario: pipeline/stage-engine / Every attempt survives a hold on every round
    def "FR4, NFR-R3: four consecutive pickups on a quota hold under an attempt limit of 3 burn nothing and never park"() {
        given:
        4.times { stages.answers << hold() }
        def refusals = 0

        when:
        4.times {
            try {
                pickup(pipeline(3), TaskState.atStageStart('build'))
            } catch (ProviderHoldRefusal ignored) {
                refusals++
            }
        }

        then: 'every pickup ended on the refusal, each as round 0, and nothing was recorded or ended'
        refusals == 4
        stages.attempts == [0, 0, 0, 0]
        persistence.entries.isEmpty()
        nothingEnded()
    }

    // Scenario: pipeline/stage-engine / The resumed round keeps its attempt number
    def "NFR-R3: a task held in attempt 2 of a stage runs attempt 2 again at the next pickup"() {
        given: 'two red rounds burn attempts 0 and 1; attempt 2 is held; the next pickup completes'
        stages.answers.addAll([
            red(),
            red(),
            hold(),
            completed()
        ])
        checks.answers << passed()

        when:
        pickup(pipeline(5), TaskState.atStageStart('build'))

        then: 'the hold left the state of the two recorded attempts'
        thrown(ProviderHoldRefusal)
        persistence.entries.size() == 2
        def left = persistence.entries.last().state
        left.attempts().size() == 2

        when: 'the next pickup, after the hold ended'
        def outcome = pickup(pipeline(5), left)

        then: 'its round is attempt 2 of the stage, recorded as such'
        stages.attempts == [0, 1, 2, 2]
        outcome instanceof TaskOutcome.Completed
        persistence.entries.last().state.attempts()*.round() == [0, 1, 2]
    }
}
