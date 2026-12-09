package com.github.oinsio.gnomish.app.condition


import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.port.GatedRound
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.Sandbox
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition

/**
 * What {@link ProviderRoundGate} closes when told a proving round (FR10, NFR-R2 of
 * add-subscription-limit-gate, design D7, D10, D18): only the conditions of the round's admission —
 * read before the round, of its executor and account — whose scope covers the round's configured
 * model, and of those every folded condition task; each condition by its own scope (D20).
 */
class ProviderRoundGateClosingScopeSpec extends ProviderRoundGateClosingSpecBase {

    // Scenario: lifecycle/provider-conditions / A round the condition does not cover closes nothing
    def "FR10: a round configured for another model than the condition's family closes nothing"() {
        given:
        def ref = recorded(due(new ModelScope(['fable'])))

        when:
        run(refusing(), new GatedRound.Stage('claude', OPUS), completed())

        then:
        tracker.listConditions()*.ref() == [ref]
    }

    // D7, D18, D20: both conditions open at once, each judged by its own scope
    // Scenario: lifecycle/provider-conditions / A round with no configured model closes only an all-model condition
    def "D7, D18, D20: a round with no configured model closes the all-model condition and not the family one beside it"() {
        given:
        recorded(due())
        def fable = recorded(due(new ModelScope(['fable'])))

        when:
        run(refusing(), UNCONFIGURED, completed())

        then:
        tracker.listConditions()*.ref() == [fable]
    }

    // D20: a round on another model closes the all-model condition alone
    def "D20: a round on another model closes the all-model condition and not a family one beside it"() {
        given:
        recorded(due())
        def fable = recorded(due(new ModelScope(['fable'])))

        when:
        run(refusing(), new GatedRound.Stage('claude', OPUS), completed())

        then:
        tracker.listConditions()*.ref() == [fable]
    }

    def "D18: a round of another executor closes nothing of claude's"() {
        given:
        def ref = recorded(due())
        def acme = new StageDefinition.Executor(ExecutorType.PROGRAM, '', [:], Sandbox.none(), 'acme')

        when:
        run(refusing(), new GatedRound.Stage('acme', acme), completed())

        then:
        tracker.listConditions()*.ref() == [ref]
    }

    // Scenario: lifecycle/provider-conditions / A condition recorded during the round is not closed by it
    def "FR10, D18: a condition recorded after the round was admitted stays open when the round completes"() {
        given:
        def gate = refusing()
        def admission = gate.admit(new GatedRound.Stage('claude', FABLE))

        when: 'another instance records a condition of the key while the round runs, and the round completes'
        def ref = recorded(due())
        gate.told(admission, completed())

        then:
        tracker.listConditions()*.ref() == [ref]
    }

    def "NFR-R2, D10: one proving round closes every duplicate condition task of the key"() {
        given:
        recorded(due())
        recorded(due())

        when:
        run(refusing(), new GatedRound.Stage('claude', FABLE), completed())

        then:
        tracker.listConditions().isEmpty()
    }
}
