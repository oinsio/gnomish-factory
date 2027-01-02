package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.domain.engine.EngineEvent
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener

/**
 * NFR-R3, FR17 of add-subscription-limit-gate (design D3, D13; crash-consistency item 10), the consult's
 * row of the provider-hold kill-point matrix ({@link ProviderHoldResumeSpec} holds the stage round's and
 * the judge check's): a scripted program round asks a question and the stage's arbiter is held on two
 * pickups. Nothing is recorded and no decision is spent while it is held, a held pickup moves nothing, and
 * the third pickup's consult decides the same round 0. In a box the asking round closed verifiable with its
 * question in the snapshot (D13), so the pickups after the first raise it from there with no second run of
 * the program; on the host a round that asked takes no snapshot, so the asking round is run again at each
 * pickup, and the answer file the held round left uncommitted in the envelope is salvaged first, as any
 * leftover of a dead round is (design D22 of add-signal-transitions).
 */
class ProviderHoldConsultResumeSpec extends ProviderHoldResumeSpecBase {

    // Scenario: pipeline/stage-engine / A consult on a quota hold spends no decision budget
    def "NFR-R3: a consult held on its answer spends no decision, a held pickup records nothing, and the next asks the same round again (host)"() {
        given:
        script([
            asking(),
            asking(),
            asking(),
            completedAnswer()
        ])

        when: 'two pickups under the hold'
        held('host', 'box-a', null)
        def frozen = tip()
        def state = stateFile()
        held('host', 'box-b', recognise('host'))

        then: 'nothing is recorded, no decision spent'
        stateAt(REGISTER).attempts().isEmpty()
        stateAt(REGISTER).consultsUsed() == 0
        stateFile() == state

        and: 'the branch gained the salvage of the first held round, which holds its answer file and nothing else'
        subjectsSince(frozen) == ['gnomish: salvage']
        gitOutput(clone, 'diff', '--name-only', frozen, tip()).readLines() == [
            ".gnomish-task/decisions/build-a0-${frozen}.json".toString()
        ]

        when: 'the pickup after the hold ended'
        scenario = 'arbiter-select-first'
        def pending = recognise('host')
        def listener = new RecordingEventListener()
        def outcome = instance('host', listener, pending, 'box-c')

        then: 'the asking round ran again at each pickup, and its consult decides round 0'
        pending == null
        requests() == ['start -'] * 4
        finished(listener).key().attempt() == 0
        consults(listener) == 1
        outcome instanceof TaskOutcome.Completed

        and:
        secondPassIsNoOp('host')
    }

    // Scenario: pipeline/stage-engine / A consult on a quota hold spends no decision budget
    // Scenario: git/git-task-persistence / A consult hold keeps the question it was asked
    def "NFR-R3, D13: in a box a held consult keeps its question in the snapshot: no program runs for it again, and the consult is asked the live question (container)"() {
        given:
        script([asking(), completedAnswer()])

        when: 'the first pickup runs the asking round, and its consult is held'
        held('container', 'box-a', null)

        then: 'the register names the round\'s verifiable snapshot; nothing is recorded, no decision spent'
        def snapshot = recognise('container')
        snapshot.close() == RoundClose.VERIFIABLE
        stateAt(REGISTER).attempts().isEmpty()
        stateAt(REGISTER).consultsUsed() == 0
        def frozen = branch()
        def state = stateFile()

        when: 'a second pickup, still under the hold'
        held('container', 'box-b', snapshot)

        then: 'it runs no program, moves nothing, records nothing'
        requests() == ['start -']
        branch() == frozen
        stateFile() == state

        when: 'the pickup after the hold ended'
        scenario = 'arbiter-select-first'
        def pending = recognise('container')
        def listener = new RecordingEventListener()
        def outcome = instance('container', listener, pending, 'box-c', watching())

        then: 'it resumes the same snapshot, and every pickup raised the question and options of the live round'
        pending.attemptCommit() == snapshot.attemptCommit()
        def asked = returned*.answer().findAll {
            it instanceof ExecutionResult.DecisionRequest
        } as List<ExecutionResult.DecisionRequest>
        asked.size() == 3
        asked[0].question().contains('Which build tool?')
        asked*.question().toSet() == [asked[0].question()] as Set
        asked*.options().toSet() == [asked[0].options()] as Set
        returned[0].answer() == asked[0]

        and: 'its consult decides round 0, the one decision spent, and only the decided round runs the program again'
        finished(listener).key().attempt() == 0
        consults(listener) == 1
        requests() == ['start -'] * 2
        outcome instanceof TaskOutcome.Completed

        and:
        secondPassIsNoOp('container')
    }

    private static int consults(RecordingEventListener listener) {
        listener.events.count {
            it instanceof EngineEvent.ArbiterConsulted
        }
    }
}
