package com.github.oinsio.gnomish.app.condition

import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.NOW
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.TEXT
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.accounts
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.law
import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.record

import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionReading
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef
import com.github.oinsio.gnomish.app.port.tracker.ConditionTask
import com.github.oinsio.gnomish.app.port.tracker.ConditionTracker
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import spock.lang.Specification

/**
 * {@link ProviderConditions}' fold (NFR-R2 of add-subscription-limit-gate, design D10, D20): the open
 * condition tasks of one executor, account and model scope are read as one condition — the latest
 * reset instant, the highest strike count, a called human when any called one — and the folded
 * condition names every task, so one close ends them all; scopes fold apart, which is {@link
 * ProviderConditionScopeFoldSpec}'s. An unreadable record holds nothing and is reported by its
 * reference (NFR-S1).
 */
class ProviderConditionFoldSpec extends Specification {

    private static final ConditionKey KEY = new ConditionKey('claude', 'team-a')
    private static final ConditionIdentity ALL = new ConditionIdentity(KEY, ModelScope.ALL)

    private final VirtualClock clock = new VirtualClock(NOW)

    private ProviderConditionView read(ConditionTracker tracker) {
        new ProviderConditions(tracker, accounts(), DeclaredExecutors.of(law()), clock).read()
    }

    private ProviderConditionView listed(List<ConditionTask> tasks) {
        read(Stub(ConditionTracker) {
            listConditions() >> tasks
        })
    }

    private static ConditionTask task(String id, Map fields = [:], boolean calledHuman = false) {
        new ConditionTask(new ConditionRef(id), new ConditionReading.Written(record(fields)), calledHuman)
    }

    // Scenario: lifecycle/provider-conditions / Two instances record the same hold at once
    def "NFR-R2: two condition tasks of one key recorded at once are read as one, with the later reset instant"() {
        given:
        def tracker = new InMemoryTracker()
        def first = tracker.recordCondition(null, record(resetsAt: NOW.plusSeconds(600)), TEXT)
        def second = tracker.recordCondition(null, record(resetsAt: NOW.plusSeconds(900)), TEXT)

        when:
        def view = read(tracker)

        then:
        view.inForce().size() == 1
        view.inForce().first().resetsAt() == NOW.plusSeconds(900)
        view.inForce().first().refs() == [first, second]
        view.open(ALL).get() == view.inForce().first()
    }

    // Scenario: lifecycle/provider-conditions / One close ends every duplicate
    def "NFR-R2: closing the folded condition of two due condition tasks closes both"() {
        given:
        def tracker = new InMemoryTracker()
        tracker.recordCondition(null, record(resetsAt: NOW.minusSeconds(120)), TEXT)
        tracker.recordCondition(null, record(resetsAt: NOW.minusSeconds(90)), TEXT)
        def view = read(tracker)
        def condition = view.open(ALL).get()

        expect: 'both are open and due, and the fold names both'
        view.isDue(condition)
        condition.refs().size() == 2

        when:
        condition.refs().each { tracker.closeCondition(it) }

        then:
        tracker.listConditions().isEmpty()
        read(tracker).open(ALL).isEmpty()
    }

    // NFR-R2, D10: each rule of the fold keeps the longer hold
    def "D10: the fold takes the highest strike count, any called human and the most recent reason"() {
        when:
        def view = listed([
            task('1', [strikes: 2, reason: 'quota', recordedAt: NOW]),
            task('2', [strikes: 1, reason: 'credit', recordedAt: NOW.plusSeconds(5)], true),
            task('3', [strikes: 0, reason: 'quota', recordedAt: NOW.plusSeconds(5)]),
        ])
        def condition = view.open(ALL).get()

        then:
        condition.strikes() == 2
        condition.calledHuman()
        condition.reason() == InfrastructureReason.CREDIT
        condition.refs()*.id() == ['1', '2', '3']
    }

    // NFR-R2, D10: no called human when none of the tasks called one; the first reason on a tie
    def "D10: the fold calls no human when none did, and keeps the first listed reason on a tie"() {
        when:
        def condition = listed([
            task('1', [reason: 'credit', strikes: 1]),
            task('2', [reason: 'quota', strikes: 2]),
        ]).open(ALL).get()

        then:
        !condition.calledHuman()
        condition.reason() == InfrastructureReason.CREDIT
        condition.strikes() == 2
    }

    // NFR-R2, D10: the latest reset instant whatever the listing order; a record without one holds until closed
    def "D10: the folded reset instant of #resets is #folded"() {
        when:
        def condition = listed(resets.withIndex().collect { reset, index ->
            task("${index}", [resetsAt: reset])
        }).open(ALL).get()

        then:
        condition.resetsAt() == folded

        where:
        resets || folded
        [
            NOW.plusSeconds(900),
            NOW.plusSeconds(600)
        ] || NOW.plusSeconds(900)
        [
            NOW.plusSeconds(600),
            NOW.plusSeconds(900)
        ] || NOW.plusSeconds(900)
        [NOW.plusSeconds(600), null] || null
        [null, NOW.plusSeconds(600)] || null
    }

    // NFR-R2, D10: a task with no reset instant keeps the folded condition in force past the other's time
    // Scenario: lifecycle/provider-conditions / A task without a reset instant outlasts one with it
    def "D10: a condition task without a reset instant outlasts one whose time has come"() {
        when:
        def view = listed([
            task('1', [resetsAt: NOW.minusSeconds(3600)]),
            task('2', [resetsAt: null])
        ])

        then:
        view.open(ALL).get().resetsAt() == null
        view.inForce()*.identity() == [ALL]
    }

    // NFR-R2: the keys fold apart, in the order each was first listed
    def "NFR-R2: condition tasks of different keys are different conditions"() {
        when:
        def view = listed([
            task('1', [account: 'team-b']),
            task('2'),
            task('3', [account: 'team-b']),
        ])

        then:
        view.open(new ConditionKey('claude', 'team-b')).collect {
            it.refs()*.id()
        } == [['1', '3']]
        view.open(KEY).collect { it.refs()*.id() } == [['2']]
        view.inForce()*.identity() == [ALL]
    }

    // NFR-S1: an unreadable record holds nothing and is reported by its reference
    def "NFR-S1: an unreadable condition task holds nothing and is listed apart"() {
        when:
        def view = listed([
            new ConditionTask(new ConditionRef('7'), new ConditionReading.Unreadable(), true),
        ])

        then:
        view.inForce().isEmpty()
        view.open(KEY).isEmpty()
        view.unreadable() == [new ConditionRef('7')]
    }
}
