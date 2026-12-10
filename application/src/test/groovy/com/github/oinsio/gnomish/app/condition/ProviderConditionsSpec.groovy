package com.github.oinsio.gnomish.app.condition

import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.NOW
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.TEXT
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.accounts
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.law
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.record

import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.ConditionTracker
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import java.time.Duration
import spock.lang.Specification

/**
 * {@link ProviderConditions}: the in-force rule (FR6, NFR-R4 of add-subscription-limit-gate, design
 * D6) over the in-memory tracker's real listing, on virtual time. A condition holds this factory
 * while it is open, names an executor the pipeline declares and this factory's account for it, and
 * its reset instant plus 60 s is later than the clock, or it has no reset instant, or it has called a
 * human.
 */
class ProviderConditionsSpec extends Specification {

    private final InMemoryTracker tracker = new InMemoryTracker()
    private final VirtualClock clock = new VirtualClock(NOW)
    private final ProviderConditions conditions =
    new ProviderConditions(tracker, accounts(), DeclaredExecutors.of(law()), clock)

    private void recorded(ConditionRecord record) {
        tracker.recordCondition(null, record, TEXT)
    }

    // Scenario: lifecycle/provider-conditions / A condition holds until its time
    def "FR6: a condition of the factory's executor and account with a reset instant in the future is in force"() {
        given:
        recorded(record(resetsAt: NOW.plusSeconds(600)))

        when:
        def view = conditions.read()

        then:
        view.inForce()*.identity()*.key() == [
            new ConditionKey('claude', 'team-a')
        ]
        view.inForce('claude')*.resetsAt() == [NOW.plusSeconds(600)]
        view.inForce('claude').first().resetsAt() == NOW.plusSeconds(600)
        view.inForce('acme').isEmpty()
        !view.isDue(view.inForce().first())
        view.readAt() == NOW
    }

    // Scenario: lifecycle/provider-conditions / A condition whose time has come holds nothing
    def "FR6: a condition whose reset instant is more than 60 seconds past holds nothing, although still open"() {
        given:
        recorded(record(resetsAt: NOW.minusSeconds(61)))

        when:
        def view = conditions.read()

        then:
        view.inForce().isEmpty()
        view.inForce('claude').isEmpty()
        view.open(new ConditionKey('claude', 'team-a')).size() == 1
        view.isDue(view.open(new ConditionKey('claude', 'team-a')).first())
    }

    // Scenario: lifecycle/provider-conditions / A clock that runs slightly behind does not resume early
    def "NFR-R4: at #past seconds past the reset instant the condition #verdict"() {
        given:
        recorded(record(resetsAt: NOW))
        clock.advance(Duration.ofSeconds(past))

        when:
        def view = conditions.read()

        then:
        view.inForce().size() == (held ? 1 : 0)
        view.isDue(view.open(new ConditionKey('claude', 'team-a')).first()) == !held

        where:
        past | held
        0 | true
        30 | true
        59 | true
        60 | false
        61 | false

        verdict = held ? 'is still in force' : 'holds nothing'
    }

    // Scenario: lifecycle/provider-conditions / A condition of another account holds nothing
    def "FR6: an open condition of another account for the executor holds nothing"() {
        given:
        recorded(record(account: 'team-b'))
        recorded(record(executor: 'acme', account: 'team-a'))

        when:
        def view = conditions.read()

        then: 'claude runs under team-a here, acme under the default account'
        view.inForce().isEmpty()
        view.open(new ConditionKey('claude', 'team-b')).size() == 1
    }

    // Scenario: lifecycle/provider-conditions / A condition of an executor the pipeline does not declare holds nothing
    def "FR6: an open condition of an executor the pipeline does not declare holds nothing"() {
        given: 'the operator names an account for a built-in the law never runs'
        def factory = new ProviderConditions(tracker, accounts([shell: 'team-a']), DeclaredExecutors.of(law()), clock)
        recorded(record(executor: 'shell', account: 'team-a'))
        recorded(record(executor: 'lint', account: 'default'))

        expect:
        factory.read().inForce().isEmpty()
    }

    // Scenario: lifecycle/provider-conditions / A condition without a reset instant holds until closed
    def "FR6: a condition without a reset instant holds whatever the clock, until it is closed"() {
        given:
        recorded(record(resetsAt: null))

        when:
        clock.advance(Duration.ofDays(30))
        def held = conditions.read()

        then:
        held.inForce()*.resetsAt == [null]
        !held.isDue(held.inForce().first())

        when:
        held.inForce().first().refs().each { tracker.closeCondition(it) }

        then:
        conditions.read().inForce().isEmpty()
    }

    // FR6, FR11: a condition that has called a human holds after its time has come
    def "FR6: a condition that called a human holds although its time has come"() {
        given:
        def ref = tracker.recordCondition(null, record(resetsAt: NOW.minusSeconds(3600), strikes: 3), TEXT)
        tracker.callHumanOnCondition(ref)

        when:
        def view = conditions.read()

        then:
        view.inForce()*.calledHuman == [true]
        view.isDue(view.inForce().first())
    }

    // FR6, D6: the declared default account is this factory's account for an executor the operator left unnamed
    def "FR6: a condition of a declared executor under the default account holds a factory that named none"() {
        given:
        recorded(record(executor: 'acme', account: 'default'))

        expect:
        conditions.read().inForce('acme')*.identity()*.key() == [
            new ConditionKey('acme', 'default')
        ]
        conditions.read().inForce('acme').first().identity().key() == new ConditionKey('acme', 'default')
    }

    // NFR-P1, D11: one read lists the conditions once and judges them at one instant
    def "D11: a read lists the open conditions once"() {
        given:
        def port = Mock(ConditionTracker)
        def factory = new ProviderConditions(port, accounts(), DeclaredExecutors.of(law()), clock)

        when:
        def view = factory.read()

        then:
        1 * port.listConditions() >> []
        0 * port._
        view.inForce().isEmpty()
        view.unreadable().isEmpty()
    }
}
