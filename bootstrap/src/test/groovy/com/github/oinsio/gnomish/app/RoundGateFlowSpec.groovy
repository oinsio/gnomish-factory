package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.tracker.inmemory.CorrespondenceEntry
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.domain.engine.ModelScope
import java.time.Instant

/**
 * The identity spec of the round gate (FR8, FR13, NFR-C1 of add-subscription-limit-gate, design D7,
 * D8, D17, D18; the single-owner row "The round port: gate and closer"): a real {@link TakeCommand}
 * assembled through its production owners ({@link TakeCommands}, so the binding is the one {@link
 * SlotWiringFactory} chooses), the in-memory tracker and the fake agent, whose every launch lands in
 * an argv log. The stage runs {@code claude} on the model {@code claude-fake-main-1}, the factory's
 * account is {@code default}, and the slot's clock stands at {@link TakeCommands#START}.
 *
 * <p>Under a condition in force covering the stage's model, a bare {@code take} claims a ready task
 * that carries no held fact (D17's risk note), launches nothing, ends on the provider hold and leaves
 * the task marked as held by that condition, the condition unchanged; under one covering another model
 * the round runs and closes nothing. An explicit {@code take <ref>} starts its round whatever is in
 * force (D8). That the refused round leaves the task branch, its register and origin untouched, on the
 * host and in a box, is {@link RoundGateRefusalMediumSpec}'s; that an interrupted verification is
 * resumed and verified under such a condition, with no executor started, no hold and no close, is
 * {@link RoundGateResumedVerificationSpec}'s (D19).
 *
 * <p>The closing half (FR10, FR13, D6, D8, D18): a due condition is closed by the first round it
 * covers; a condition a human closed holds nothing from the next take; an explicit take's completed
 * round closes a condition in force, and the task that condition held is claimed and started again.
 * The fixture is {@link RoundGateFlowSpecBase}'s.
 */
class RoundGateFlowSpec extends RoundGateFlowSpecBase {

    // Scenario: pipeline/stage-engine / A round on a held model is not started
    // Scenario: lifecycle/provider-conditions / A round refused by a condition is no strike
    def "FR8, D17: a bare take claims a ready task with no held fact, launches nothing under a condition on its model, and marks it held"() {
        given: 'a ready task the tracker holds no held fact for, and a condition on the family of its stage\'s model'
        conditionOn(new ModelScope(['main']))
        assert tracker.listReady(10)*.heldBy() == [null]
        def before = tracker.listConditions()

        when:
        def exit = take()

        then: 'the run ends on the provider hold, and the fake agent was never launched'
        exit == 17
        launched().isEmpty()

        and: 'the task is marked as held by the condition, which is not written again: its strike count is unchanged'
        heldEntries()*.held() == [
            new ConditionIdentity(KEY, new ModelScope(['main']))
        ]
        tracker.listConditions() == before
        tracker.listConditions()*.reading()*.record()*.strikes() == [0]
    }

    // Scenario: pipeline/stage-engine / A round on another model runs
    def "FR8: a bare take runs the round under a condition on another model"() {
        given:
        conditionOn(new ModelScope(['opus']))

        when:
        def exit = take()

        then:
        exit != 17
        launched().size() >= 1
        launched()[0].contains('claude-fake-main-1')
        heldEntries().isEmpty()

        and: 'the completed round closed nothing it does not cover (FR10)'
        tracker.listConditions().size() == 1
    }

    // Scenario: tracker/tracker-take / Explicit take runs under an open condition
    def "FR13: an explicit take claims and starts its round under a condition covering every model"() {
        given:
        conditionOn(ModelScope.ALL)

        when:
        def exit = take(REF.id())

        then:
        exit != 17
        launched().size() >= 1
        heldEntries().isEmpty()

        and: 'its completed round closed the condition it covers (D8)'
        tracker.listConditions().isEmpty()
    }

    // Scenario: lifecycle/provider-conditions / The first successful round after the time closes the condition
    def "FR10, D6: a bare take's first completed round after the condition's time closes the condition it covers"() {
        given:
        dueOn(new ModelScope(['main']))

        when:
        def exit = take()

        then:
        exit != 17
        launched().size() >= 1
        tracker.listConditions().isEmpty()
    }

    // Scenario: lifecycle/provider-conditions / A human ends the hold with one action
    def "FR10: a condition in force that a human closed holds nothing from the next read: a bare take claims and starts its round"() {
        given: 'a condition in force on the stage\'s model has held the task'
        def ref = conditionOn(new ModelScope(['main']))
        assert take() == 17
        assert launched().isEmpty()
        returnedByTheReaper()

        when: 'a human closes the condition task, and the factory takes again'
        tracker.closeCondition(ref)
        def exit = take()

        then:
        exit != 17
        launched().size() >= 1
    }

    // Scenario: lifecycle/provider-conditions / A successful explicit take ends the hold for every task
    def "FR13, D8: an explicit take's completed round closes the condition in force, and the task it held is claimed and started"() {
        given: 'a condition in force on the stage\'s model holds GATE-1, and a second task is ready'
        // A family condition, so the first bare take claims and its round meets the gate: under an
        // all-model condition a bare take claims nothing at all (FR7, task 9.2).
        conditionOn(new ModelScope(['main']))
        assert take() == 17
        assert heldEntries()*.held() == [
            new ConditionIdentity(KEY, new ModelScope(['main']))
        ]
        returnedByTheReaper()
        assert tracker.listReady(10)*.heldBy() == [
            new ConditionIdentity(KEY, new ModelScope(['main']))
        ]
        def second = new TaskRef('GATE-2')
        seedReady(second)

        when: 'the operator takes the second task by name'
        def explicit = take(second.id())

        then: 'its round ran and the condition is closed'
        explicit != 17
        def afterExplicit = launched().size()
        afterExplicit >= 1
        tracker.listConditions().isEmpty()

        when: 'a bare take of the same account follows'
        def bare = take()

        then: 'it claims the task the condition held and starts its round'
        bare != 17
        launched().size() > afterExplicit
        harness.thread(REF).findAll {
            it.kind() == CorrespondenceEntry.Kind.CLAIM
        }.size() == 2
    }

    // FR5, FR8, FR10, FR11, NFR-R2, D20: one limit, one condition, end to end
    def "D20: a round on another model meets an all-model hold under a fable condition, and after its time the next round closes it alone"() {
        given: 'a fable condition in force until the next year, and the agent answering with the five-hour hold'
        def fable = conditionOn(new ModelScope(['fable']), Instant.parse('2027-01-01T00:00:00Z'))
        def fableRecord = tracker.listConditions().first().reading()
        playing('quota-all-models')

        when: 'a bare take runs the round on the main model, which the fable condition does not cover'
        def held = take()

        then: 'it meets the all-model hold: two condition tasks, the fable one unchanged, the task held by the new one'
        held == 17
        launched().size() == 1
        tracker.listConditions().size() == 2
        tracker.listConditions().find {
            it.ref() == fable
        }.reading() == fableRecord
        def every = tracker.listConditions().find { it.ref() != fable }
        every.reading().record().identity() == new ConditionIdentity(KEY, ModelScope.ALL)
        every.reading().record().strikes() == 0
        heldEntries()*.held() == [
            new ConditionIdentity(KEY, ModelScope.ALL)
        ]

        when: 'after the all-model condition\'s time, the task is taken again and its round completes'
        returnedByTheReaper()
        playing('plain-round')
        slotStart = every.reading().record().resetsAt().plusSeconds(120)
        def ran = take()

        then: 'the round ran and closed the all-model condition alone'
        ran != 17
        launched().size() >= 1
        tracker.listConditions()*.ref() == [fable]
        tracker.listConditions().first().reading() == fableRecord
    }
}
