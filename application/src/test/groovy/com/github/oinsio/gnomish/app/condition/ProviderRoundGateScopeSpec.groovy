package com.github.oinsio.gnomish.app.condition

import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.NOW

import com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.port.GatedRound

/**
 * The gate of {@link ProviderRoundGate} over conditions of one key with different scopes (FR8 of
 * add-subscription-limit-gate, design D7, D20 "One limit, one condition"): each condition is its own
 * limit, judged by its own time and its own scope, and a round is refused by any condition in force
 * that covers its model, which the refusal names.
 */
class ProviderRoundGateScopeSpec extends ProviderRoundGateClosingSpecBase {

    // Scenario: lifecycle/provider-conditions / Conditions of different scopes hold separately
    def "D20: an all-model condition whose time has come and a fable condition in force hold separately"() {
        given:
        recorded(due())
        def fable = recorded(ConditionFixtures.record(scope: new ModelScope(['fable']), resetsAt: NOW.plusSeconds(600)))

        when: 'a round configured for another model'
        def admission = refusing().admit(new GatedRound.Stage('claude', OPUS)) as ProviderAdmission

        then: 'starts, with both conditions of its key in its admission'
        admission.open()*.identity()*.scope() == [
            ModelScope.ALL,
            new ModelScope(['fable'])
        ]

        when: 'a round configured for a fable model'
        refusing().admit(new GatedRound.Stage('claude', FABLE))

        then: 'does not start, and the refusal names the fable condition'
        def refused = thrown(ProviderHoldRefusal)
        refused.scope() == new ModelScope(['fable'])
        refused.message.contains(fable.id())
    }

    // D20: a family condition in force beside an all-model one in force — any covering one refuses
    def "D20: a round is refused by the all-model condition in force although a family one beside it does not cover it"() {
        given:
        recorded(ConditionFixtures.record(scope: new ModelScope(['fable']), resetsAt: NOW.plusSeconds(600)))
        def every = recorded(ConditionFixtures.record(resetsAt: NOW.plusSeconds(300)))

        when:
        refusing().admit(new GatedRound.Stage('claude', OPUS))

        then:
        def refused = thrown(ProviderHoldRefusal)
        refused.scope() == ModelScope.ALL
        refused.resetsAt() == NOW.plusSeconds(300)
        refused.message.contains(every.id())
    }
}
