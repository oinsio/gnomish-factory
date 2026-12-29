package com.github.oinsio.gnomish.app.condition

import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.NOW
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.record

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef
import com.github.oinsio.gnomish.domain.engine.ConsultOption
import com.github.oinsio.gnomish.domain.engine.ConsultOutcome
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.port.GatedRound
import com.github.oinsio.gnomish.domain.engine.port.RoundEnd
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * When {@link ProviderRoundGate} closes (FR10, FR13 of add-subscription-limit-gate, design D6, D8,
 * D18), through its closer {@link ProviderConditionCloser}: told that a round it admitted proved the
 * provider answers, it closes a due condition the round covers; under the gate of an explicit take it
 * closes one in force too; time alone closes nothing, and a failed close is logged and left. Which
 * conditions a proving round closes is {@link ProviderRoundGateClosingScopeSpec}'s; which round ends
 * prove the provider answers is {@link ProviderConditionCloserProofSpec}'s.
 */
class ProviderRoundGateClosingSpec extends ProviderRoundGateClosingSpecBase {

    // Scenario: lifecycle/provider-conditions / The first successful round after the time closes the condition
    def "FR10: a round a due condition covers, completed with reported usage, closes it"() {
        given:
        recorded(due(new ModelScope(['fable'])))

        when:
        run(refusing(), new GatedRound.Stage('claude', FABLE), completed())

        then:
        tracker.listConditions().isEmpty()
    }

    def "D18: a covered round with no reported usage — a Claude round whose usage could not be read — closes nothing"() {
        given:
        def ref = recorded(due())

        when:
        run(refusing(), new GatedRound.Stage('claude', FABLE), completed(ExecutorUsage.none()))

        then:
        tracker.listConditions()*.ref() == [ref]
    }

    // Scenario: lifecycle/provider-conditions / An answered consult closes the condition
    def "FR10: a consult the due condition covers that answered (#name) closes it"() {
        given:
        recorded(due())

        when:
        run(refusing(), new GatedRound.Consult('claude', FABLE), new RoundEnd.Consulted(outcome))

        then:
        tracker.listConditions().isEmpty()

        where:
        name | outcome
        'decided' | new ConsultOutcome.Decided(new ConsultOption.Gnome(UntrustedText.agent('a')), null, REPORTED, [])
        'cannot decide' | new ConsultOutcome.CannotDecide(UntrustedText.agent('no option fits'), REPORTED, [])
    }

    // Scenario: lifecycle/provider-conditions / Time alone closes nothing
    def "FR10: a condition whose time has come stays open while no round it covers has proved anything"() {
        given:
        def ref = recorded(due(new ModelScope(['fable'])))
        def gate = refusing()

        when: 'time passes, the conditions are read before rounds, and only rounds it does not cover complete'
        clock.advance(java.time.Duration.ofDays(7))
        gate.admit(new GatedRound.Stage('claude', FABLE))
        run(gate, new GatedRound.Stage('claude', OPUS), completed())

        then:
        tracker.listConditions()*.ref() == [ref]
    }

    def "FR13, D8: the gate of an explicit take closes a condition in force that its completed round covers"() {
        given:
        recorded(record(resetsAt: NOW.plusSeconds(3600)))

        when:
        run(admittingAll(), new GatedRound.Stage('claude', FABLE), completed())

        then:
        tracker.listConditions().isEmpty()
    }

    def "D18: a close that fails is logged and left, and the next condition task of the key is still closed"() {
        given:
        def first = recorded(due())
        def second = recorded(due())
        def real = tracker
        tracker = new InMemoryTracker() {
                    @Override
                    List listConditions() {
                        real.listConditions()
                    }

                    @Override
                    void closeCondition(ConditionRef ref) {
                        if (ref == first) {
                            throw new IllegalStateException('tracker down')
                        }
                        real.closeCondition(ref)
                    }
                }
        def gate = refusing()

        when:
        def events = LogCaptureSupport.capture(ProviderConditionCloser, Level.DEBUG) {
            run(gate, new GatedRound.Stage('claude', FABLE), completed())
        }

        then:
        real.listConditions()*.ref() == [first]
        second != first
        events.size() == 1
        events[0].level == Level.WARN
        events[0].formattedMessage.startsWith(OperatorEvent.PROVIDER_CONDITION_NOT_CLOSED.head())
        events[0].formattedMessage.contains(first.id())
        events[0].throwableProxy.message == 'tracker down'
    }
}
