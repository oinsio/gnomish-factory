package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.tracker.inmemory.CorrespondenceEntry
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.engine.ModelScope
import spock.lang.Timeout

/**
 * The success metrics of add-subscription-limit-gate measured end to end (task 12.1): real bare
 * {@code take}s and real {@code serve --drain} passes of factories of one account ({@code default})
 * over one in-memory tracker, the fake agent answering every round with the five-hour hold until a
 * feature switches it to a plain round; every agent launch lands in the fake's argv log, the count M2
 * and M5 are measured on. The fixture is {@link ProviderConditionFlowSpecBase}'s.
 *
 * <p>Implements M1, M2, M3, M5 of add-subscription-limit-gate.
 */
@Timeout(300)
class ProviderConditionFlowSpec extends ProviderConditionFlowSpecBase {

    private static final ConditionIdentity EVERY_MODEL = new ConditionIdentity(KEY, ModelScope.ALL)

    def "M1: a stage with an attempt limit of 3 whose every round meets a quota burns 0 attempts and escalates nothing"() {
        given: 'the agent answers every round with the hold'
        playing('quota-all-models')

        when: 'the task is taken five times, each time after the condition\'s time has come'
        def exits = [take()]
        4.times {
            returnedByTheReaper()
            timeComes(theCondition())
            exits << take()
        }

        then: 'four rounds met the hold, one more than the attempt limit; the fifth take, the condition calling a human, claimed nothing'
        exits == [17, 17, 17, 17, 0]
        launched().size() == 4

        and: '0 attempts burned: no round is recorded on the task branch'
        recordedAttempts(REF) == [rounds: [], attempts: 0]

        and: '0 escalations: the task is back in Ready, never parked, held by the one condition'
        noneEscalated([REF])
        tracker.fetchTask(REF).state() instanceof TrackerTaskState.Ready
        tracker.listReady(10)*.heldBy() == [EVERY_MODEL]

        and: 'the strikes went to the condition, which called a human at the third'
        tracker.listConditions().size() == 1
        tracker.listConditions().first().reading().record().strikes() == 3
        tracker.listConditions().first().calledHuman()
    }

    def "M2: with two factories on one account and ten ready tasks, a recorded hold costs 0 claims on the second and 0 launches on either until its time comes"() {
        given: 'ten ready tasks'
        def refs = [REF] + fresh(9)
        fresh(9).each { seedReady(it) }
        playing('quota-all-models')

        when: 'factory A drains: its first round meets the hold and records it'
        drain('home-a')

        then:
        launched().size() == 1
        claims(refs) == 1
        theCondition().identity() == EVERY_MODEL

        when: 'factory B drains twice, and factory A again, while the condition is in force'
        drain('home-b')
        drain('home-b')
        drain('home-a')

        then: '0 claims on the second factory, and 0 launches on either'
        claims(refs) == 1
        tracker.listReady(100).size() == 9
        launched().size() == 1
        noneEscalated(refs)

        when: 'the condition\'s time comes and factory B drains with a plain agent'
        timeComes(theCondition())
        playing('plain-round')
        drain('home-b')

        then: 'it claims and launches again: the counts above were the hold\'s, not a dead feed\'s'
        claims(refs) > 1
        launched().size() >= 1
    }

    // The head-zone pick (D4 of add-factory-serve) is drawn inside the group that leads (D21): the
    // one returned task is the only candidate of the draw, so it leads whatever an unseeded Random
    // answers, and one run measures the order. The draw is pinned value by value in
    // FeedPolicyHeadZoneSpec and FeedHeldTaskSpec.
    def "M3: after the condition is closed the interrupted task is the first one claimed, and its next round is the attempt it had"() {
        given: 'four fresh tasks besides the one the hold interrupts'
        def freshTasks = [REF] + fresh(3)
        fresh(3).each { seedReady(it) }
        def interrupted = new TaskRef('HELD-1')
        seedReady(interrupted)
        playing('quota-all-models')
        assert take(interrupted.id()) == 17
        def condition = tracker.listConditions().first().ref()
        harness.returnToReady(interrupted)

        when: 'a human closes the condition and a bare take runs with a plain agent'
        tracker.closeCondition(condition)
        playing('plain-round')
        def exit = take()

        then: 'the interrupted task was claimed, no fresh one, and its one round is the attempt it had'
        exit != 17
        entries(interrupted, CorrespondenceEntry.Kind.CLAIM) == 2
        claims(freshTasks) == 0
        recordedRounds(interrupted) == ['gnomish: round build#0']
    }

    // Scenario: lifecycle/provider-conditions / Nothing is launched while a condition is in force
    def "NFR-C1: ten serve feed cycles under a condition covering every model launch the agent zero times"() {
        given: 'three ready tasks, and a condition on every model in force for an hour on the daemons\' clock'
        def refs = [REF] + fresh(2)
        fresh(2).each { seedReady(it) }
        conditionOn(ModelScope.ALL)
        def recorded = theCondition()

        when: 'ten feed cycles run while it is in force'
        10.times { drain('home-a') }

        then: 'the agent CLI was never launched, nothing was claimed, and the condition is unchanged'
        launched().isEmpty()
        claims(refs) == 0
        theCondition() == recorded
    }

    def "M5: no request reaches the provider while a condition is in force, over many feed cycles and bare takes"() {
        given: 'three ready tasks, and a hold a real serve round met and recorded'
        def refs = [REF] + fresh(2)
        fresh(2).each { seedReady(it) }
        playing('quota-all-models')
        drain('home-a')
        assert launched().size() == 1
        def recorded = theCondition()

        when: 'five feed cycles and five bare takes run while it is in force'
        def exits = (1..5).collect {
            drain('home-a')
            take()
        }

        then: 'the launch log holds the one round that met the hold, and the condition learned nothing new'
        exits.every { it == 0 }
        launched().size() == 1
        claims(refs) == 1
        theCondition() == recorded

        when: 'a human closes the condition and the factory drains with a plain agent'
        tracker.closeCondition(tracker.listConditions().first().ref())
        playing('plain-round')
        drain('home-a')

        then: 'the two ready tasks are claimed and launched'
        claims(refs) == 3
        launched().size() == 2
    }
}
