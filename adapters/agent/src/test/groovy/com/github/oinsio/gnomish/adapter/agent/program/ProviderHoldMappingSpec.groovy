package com.github.oinsio.gnomish.adapter.agent.program

import com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.executorcontract.ExecutorResult
import com.github.oinsio.gnomish.executorcontract.FailureClass
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.executorcontract.ProviderHold
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.executorcontract.Usage
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * FR4 of add-subscription-limit-gate (design D3, the single-owner row "The contract-to-engine result
 * mapping"): the one mapping of a contract result into the engine's raises a provider hold — a {@code
 * failed/infrastructure} result with the reason {@code quota} or {@code credit} — as the run's {@link
 * ProviderHoldRefusal}, in every role and for a consult alike, carrying the wire's reset instant as an
 * {@link Instant} and its family words as a {@link ModelScope}; every other failure maps as before.
 */
class ProviderHoldMappingSpec extends Specification {

    static final Stop.DecisionNeeded REQUEST =
    new Stop.DecisionNeeded(UntrustedText.agent('Which base?'), ConsultOptions.ofGnome([
        UntrustedText.agent('main'),
        UntrustedText.agent('dev')
    ]))

    static ExecutorResult held(InfrastructureReason reason, ProviderHold hold) {
        new ExecutorResult(Status.FAILED, FailureClass.INFRASTRUCTURE, null, UntrustedText.agent('weekly limit reached'),
                null, Usage.absent(), [], null, null, null, reason, hold)
    }

    static ExecutionResult round(Role role, ExecutorResult result) {
        ProgramResultMapping.toEngine('acme', role, new AttemptKey('T-1', 'build', 0), result, [], [])
    }

    def "FR4: a #reason hold in the role #role leaves the round mapping as the refusal, its time and scope read"() {
        when:
        round(role, held(reason, new ProviderHold(1_800_000_000L, ['opus', 'sonnet'])))

        then:
        def refused = thrown(ProviderHoldRefusal)
        refused.executor() == 'acme'
        refused.reason() == reason
        refused.resetsAt() == Instant.ofEpochSecond(1_800_000_000L)
        refused.scope() == new ModelScope(['opus', 'sonnet'])

        where:
        [reason, role] << [
            [
                InfrastructureReason.QUOTA,
                InfrastructureReason.CREDIT
            ],
            [
                Role.TRANSFORM,
                Role.VERDICT,
                Role.DECISION
            ]
        ].combinations()
    }

    def "FR4: a hold that named #what is refused with #expected"() {
        when:
        round(Role.TRANSFORM, held(InfrastructureReason.CREDIT, hold))

        then:
        def refused = thrown(ProviderHoldRefusal)
        refused.resetsAt() == resetsAt
        refused.scope() == scope

        where:
        what | hold || resetsAt | scope
        'nothing' | null || null | ModelScope.ALL
        'a scope only' | new ProviderHold(null, ['opus']) || null | new ModelScope(['opus'])
        'a time only' | new ProviderHold(0L, []) || Instant.EPOCH | ModelScope.ALL
        expected = (resetsAt == null ? 'no time' : 'its time') + ' and ' + (scope == ModelScope.ALL ? 'every model' : 'its scope')
    }

    def "FR4: a #reason hold leaves the consult mapping as the refusal, never as cannot-consult"() {
        when:
        ConsultResultMapping.toConsult('arbiter', REQUEST, held(reason, new ProviderHold(1L, ['opus'])), [], [])

        then:
        def refused = thrown(ProviderHoldRefusal)
        refused.executor() == 'arbiter'
        refused.reason() == reason
        refused.resetsAt() == Instant.ofEpochSecond(1L)

        where:
        reason << [
            InfrastructureReason.QUOTA,
            InfrastructureReason.CREDIT
        ]
    }

    def "FR4: an infrastructure failure for any other reason (#reason) stays the round's failure"() {
        when:
        def result = round(Role.TRANSFORM, held(reason, null))

        then:
        (result.status() as ExecutionResult.Failed).failureClass() == ExecutionResult.FailureClass.INFRASTRUCTURE

        where:
        reason << InfrastructureReason.values().findAll {
            it != InfrastructureReason.QUOTA && it != InfrastructureReason.CREDIT
        }
    }
}
