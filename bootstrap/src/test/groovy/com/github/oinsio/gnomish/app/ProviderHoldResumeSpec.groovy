package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.EngineEvent
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.testfixtures.JudgeChecks
import com.github.oinsio.gnomish.testfixtures.standin.StandIn
import spock.lang.PendingFeature

/**
 * NFR-R3 of add-subscription-limit-gate (design D3; crash-consistency item 10), the kill-point matrix of
 * a provider hold: a round that ends on a hold — a stage round, a judge check, a consult — leaves the run
 * as the refusal before anything is recorded. On a real bare origin, on the host and in a daemon-free box
 * ({@link ProviderHoldResumeSpecBase}): a second pickup under the hold ends the same way and moves nothing
 * on the branch, its register or origin; the pickup after the hold ended starts the same round under the
 * same attempt number, and a recovery pass after it changes nothing.
 */
class ProviderHoldResumeSpec extends ProviderHoldResumeSpecBase {

    // Scenario: pipeline/stage-engine / The resumed round keeps its attempt number
    // Scenario: pipeline/stage-engine / A stage round on a quota hold burns no attempt
    def "NFR-R3: a stage round held in attempt 1 is not recorded, and the pickup after the hold starts attempt 1 again (#mode)"() {
        given: 'attempt 0 fails a verdict; attempt 1 is held on two pickups; the round run again completes'
        script([
            StandIn.data('executor-result#quality').trim(),
            hold(),
            hold(),
            completedAnswer()
        ])

        when: 'the first instance burns attempt 0 and meets the hold in attempt 1'
        def refused = held(mode, 'box-a', null)

        then: 'the run ends on the refusal, with attempt 0 the only one recorded'
        refused.reason() == InfrastructureReason.QUOTA
        stateAt(REGISTER).attempts()*.result() == [
            AttemptRecord.Result.QUALITY_FAILURE
        ]
        def frozen = branch()

        when: 'a second pickup, still under the hold'
        held(mode, 'box-b', recognise(mode))

        then: 'origin and the tree at the register are where the first hold left them; on the host nothing moved at all'
        originTip() == frozen[2]
        gitOutput(clone, 'rev-parse', REGISTER) == tip()
        gitOutput(clone, 'rev-parse', tip() + '^{tree}') == gitOutput(clone, 'rev-parse', frozen[0] + '^{tree}')
        mode == 'container' || branch() == frozen

        when: 'the pickup after the hold ended'
        def pending = recognise(mode)
        def listener = new RecordingEventListener()
        def outcome = instance(mode, listener, pending, 'box-c')

        then: 'no verification is pending, and the round runs again as attempt 1, recorded as such'
        pending == null
        requests() == ['start -'] * 4
        finished(listener).key().attempt() == 1
        outcome instanceof TaskOutcome.Completed
        stateAt(REGISTER).attempts()*.round() == [0, 1]

        and:
        secondPassIsNoOp(mode)

        where:
        mode << ['host', 'container']
    }

    @PendingFeature(reason = 'task 4.3 of add-subscription-limit-gate, finding H1: in a box every held pickup closes its round UNVERIFIABLE before the refusal is raised, so it appends one more unverified-snapshot commit (same tree, local only) and moves the register')
    def "NFR-R3: a second pickup under a hold moves nothing on the branch or its register (container)"() {
        given:
        script([hold(), hold()])
        held('container', 'box-a', null)
        def frozen = branch()

        when:
        held('container', 'box-b', recognise('container'))

        then:
        branch() == frozen
    }

    // Scenario: pipeline/stage-engine / A judge check on a quota hold records no cannot-verify
    def "NFR-R3: a judge held on its verdict records nothing, a held pickup moves nothing, and the next verifies the same attempt commit (#mode)"() {
        given: 'the round completes once; its judge is held until the last pickup'
        judge = JudgeChecks.agent('criteria.md', FakeAgentSupport.JUDGE_MODEL)
        script([completedAnswer()])

        when: 'the first instance runs the round, and its judge is held'
        held(mode, 'box-a', null)

        then: 'no attempt is recorded, no cannot-verify'
        stateAt(REGISTER).attempts().isEmpty()
        def frozen = branch()
        def attemptCommit = recognise(mode).attemptCommit()

        when: 'a second pickup, still under the hold'
        held(mode, 'box-b', recognise(mode))

        then: 'it moves nothing'
        branch() == frozen

        when: 'the pickup after the hold ended'
        scenario = FakeAgentSupport.JUDGE_SCENARIO
        def pending = recognise(mode)
        def outcome = instance(mode, new RecordingEventListener(), pending, 'box-c')

        then: 'it verifies the same attempt commit: the program is asked nothing more, and the pass is round 0'
        pending.attemptCommit() == attemptCommit
        requests() == ['start -']
        outcome instanceof TaskOutcome.Completed
        with(stateAt(REGISTER).attempts()) {
            size() == 1
            it[0].round() == 0
            it[0].result() == AttemptRecord.Result.PASSED
        }

        and:
        secondPassIsNoOp(mode)

        where:
        mode << ['host', 'container']
    }

    // Scenario: pipeline/stage-engine / A consult on a quota hold spends no decision budget
    def "NFR-R3: a consult held on its answer spends no decision, a held pickup moves nothing, and the next asks the same round again (host)"() {
        expect:
        consultHeldThenDecided('host')
    }

    @PendingFeature(reason = 'task 4.3 of add-subscription-limit-gate, finding H2: a program round that asked a decision closes VERIFIABLE and its snapshot holds no answer file, so the pickup after a consult hold re-verifies it as a completed round and the question is lost')
    def "NFR-R3: a consult held on its answer spends no decision, a held pickup moves nothing, and the next asks the same round again (container)"() {
        expect:
        consultHeldThenDecided('container')
    }

    /** The consult row: held on two pickups, the third asks the same round 0 again and its consult decides. */
    private boolean consultHeldThenDecided(String mode) {
        def question = asking()
        script([
            question,
            question,
            question,
            completedAnswer()
        ])
        held(mode, 'box-a', null)
        // Nothing is recorded, no consult counted, nothing parked.
        assert stateAt(REGISTER).attempts().isEmpty()
        assert stateAt(REGISTER).consultsUsed() == 0
        def frozen = branch()
        held(mode, 'box-b', recognise(mode))
        assert branch() == frozen
        scenario = 'arbiter-select-first'
        def pending = recognise(mode)
        def listener = new RecordingEventListener()
        def outcome = instance(mode, listener, pending, 'box-c')
        assert pending == null
        assert requests() == ['start -'] * 4
        assert finished(listener).key().attempt() == 0
        assert listener.events.count {
            it instanceof EngineEvent.ArbiterConsulted
        } == 1
        assert outcome instanceof TaskOutcome.Completed
        secondPassIsNoOp(mode)
        true
    }
}
