package com.github.oinsio.gnomish.app.port.tracker

import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * ReadyTask: one listReady entry — a TaskRef paired with AbortFacts, in
 * adapter queue order (design D1 sketch). Implements FR1, FR10 of
 * add-tracker-port.
 */
class ReadyTaskSpec extends Specification {

    // FR1, FR10: ref and abortFacts round-trip exactly as constructed
    def "exposes ref and abortFacts exactly as constructed"() {
        given:
        def ref = new TaskRef('github:owner/repo#42')
        def facts = new AbortFacts(1, null)

        when:
        def readyTask = new ReadyTask(ref, facts, false, false, UntrustedText.tracker('fixture title'))

        then:
        readyTask.ref() == ref
        readyTask.abortFacts() == facts
    }

    // FR7: returned round-trips exactly as constructed, both true and false
    def "exposes returned exactly as constructed"() {
        given:
        def ref = new TaskRef('github:owner/repo#42')
        def facts = AbortFacts.none()

        expect:
        new ReadyTask(ref, facts, true, false, UntrustedText.tracker('fixture title')).returned()
        !new ReadyTask(ref, facts, false, false, UntrustedText.tracker('fixture title')).returned()
    }

    // FR1: ready tasks are values — equal content means equal entries
    def "entries with the same components are equal values"() {
        given:
        def ref = new TaskRef('github:owner/repo#42')

        expect:
        new ReadyTask(ref, AbortFacts.none(), false, false, UntrustedText.tracker('fixture title')) == new ReadyTask(ref, AbortFacts.none(), false, false, UntrustedText.tracker('fixture title'))

        and: 'a differing abortFacts makes them unequal'
        new ReadyTask(ref, AbortFacts.none(), false, false, UntrustedText.tracker('fixture title')) != new ReadyTask(ref, new AbortFacts(1, null), false, false, UntrustedText.tracker('fixture title'))

        and: 'FR7: a differing returned makes them unequal'
        new ReadyTask(ref, AbortFacts.none(), false, false, UntrustedText.tracker('fixture title')) != new ReadyTask(ref, AbortFacts.none(), true, false, UntrustedText.tracker('fixture title'))
    }

    // FR9, FR16 of add-subscription-limit-gate: the held fact is the identity of the holding
    //     condition (D20), and an entry built by a reader with no held marker is held by nothing
    def "carries the held fact, none by default"() {
        given:
        def ref = new TaskRef('github:owner/repo#42')
        def key = new ConditionIdentity(new ConditionKey('claude', 'default'), new ModelScope(['fable']))

        expect:
        new ReadyTask(ref, AbortFacts.none(), true, false, UntrustedText.tracker('t'), new ClaimFacts.None(), key).heldBy() == key
        new ReadyTask(ref, AbortFacts.none(), true, false, UntrustedText.tracker('t')).heldBy() == null

        and: 'a differing held fact makes two entries unequal'
        new ReadyTask(ref, AbortFacts.none(), true, false, UntrustedText.tracker('t'), new ClaimFacts.None(), key) !=
                new ReadyTask(ref, AbortFacts.none(), true, false, UntrustedText.tracker('t'))
    }
}
