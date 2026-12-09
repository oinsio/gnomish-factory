package com.github.oinsio.gnomish.app.port.run

import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.port.RunEndingRefusal
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import java.time.Instant
import spock.lang.Specification

/**
 * FR4 of add-subscription-limit-gate (design D3): the provider-hold refusal is a run-ending refusal that
 * carries what the run's classifier and the operator need — the executor, the reason, the reset
 * instant and the model scope — and its message is the operator's line, composed by the factory.
 */
class ProviderHoldRefusalSpec extends Specification {

    static final Instant RESET = Instant.ofEpochSecond(1_800_000_000L)

    def "FR4: the refusal is a run-ending refusal carrying the executor, the reason, the reset instant and the scope"() {
        when:
        def refusal = new ProviderHoldRefusal('acme', InfrastructureReason.QUOTA, RESET, new ModelScope(['opus']))

        then:
        refusal instanceof RunEndingRefusal
        refusal.executor() == 'acme'
        refusal.reason() == InfrastructureReason.QUOTA
        refusal.resetsAt() == RESET
        refusal.scope() == new ModelScope(['opus'])

        and: 'FR14: the same facts as one value, which the take result carries'
        refusal.hold() == new ProviderHold('acme', InfrastructureReason.QUOTA, RESET, new ModelScope(['opus']))
    }

    def "FR4: the operator line names the executor, the reason, #what"() {
        expect:
        new ProviderHoldRefusal('acme', reason, reset, scope).message == line

        where:
        what | reason | reset | scope || line
        'the reset instant and the models' | InfrastructureReason.QUOTA | RESET | new ModelScope(['opus', 'sonnet']) ||
        "executor 'acme' reported a provider hold (quota) until 2027-01-15T08:00:00Z on the models [opus, sonnet];" +
        ' the round is not recorded and is started again at the next pickup'
        'no reset time and every model' | InfrastructureReason.CREDIT | null | ModelScope.ALL ||
                "executor 'acme' reported a provider hold (credit) with no reset time on every model;" +
                ' the round is not recorded and is started again at the next pickup'
    }
}
