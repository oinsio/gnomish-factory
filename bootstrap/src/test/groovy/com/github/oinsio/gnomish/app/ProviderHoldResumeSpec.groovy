package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.git.RoundSubject
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.testfixtures.JudgeChecks
import com.github.oinsio.gnomish.testfixtures.standin.StandIn

/**
 * NFR-R3 of add-subscription-limit-gate (design D3, D14; crash-consistency item 10), the kill-point matrix
 * of a provider hold for a stage round and a judge check (the consult's row is {@link
 * ProviderHoldConsultResumeSpec}): a round that ends on a hold leaves the run as the refusal before
 * anything is recorded. On a real bare origin, on the host and in a daemon-free box ({@link
 * ProviderHoldResumeSpecBase}): a second pickup under the hold ends the same way and leaves the state file
 * at the register unchanged; on the host the branch and its register do not move, in a box a held stage
 * round adds its one local unverified snapshot and a held judge check moves nothing (D14); the pickup after
 * the hold ended starts the same round under the same attempt number, and a recovery pass after it changes
 * nothing.
 */
class ProviderHoldResumeSpec extends ProviderHoldResumeSpecBase {

    // Scenario: pipeline/stage-engine / The resumed round keeps its attempt number
    // Scenario: pipeline/stage-engine / A stage round on a quota hold burns no attempt
    // Scenario: cli/manual-run / A provider hold in run exits 17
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
        new RunExitCodeMapper().getExitCode(refused) == 17
        stateAt(REGISTER).attempts()*.result() == [
            AttemptRecord.Result.QUALITY_FAILURE
        ]
        def frozen = branch()
        def state = stateFile()

        when: 'a second pickup, still under the hold'
        held(mode, 'box-b', recognise(mode))

        then: 'the state file at the register is unchanged, and the branch moves as its medium closes a held round (D14)'
        stateFile() == state
        heldStageMoved(mode, frozen, 'build', 1)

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

    // Scenario: git/git-task-persistence / A held stage round closes unverifiable and records nothing
    def "NFR-R3, D14: in a box each pickup under a stage hold leaves the register on the round's unverified snapshot and records nothing"() {
        given:
        script([hold(), hold()])

        when: 'the first pickup meets the hold in round 0'
        held('container', 'box-a', null)

        then: 'the register names the round\'s unverified snapshot, local only, on the commit the round opened on; nothing is recorded'
        subjectsSince(created) == [
            RoundSubject.unverifiedSnapshot('build', 0, RoundToken.of(created))
        ]
        gitOutput(clone, 'rev-parse', REGISTER) == tip()
        parents(tip()) == [created]
        originTip() == created
        stateFile() == gitOutput(clone, 'rev-parse', created + ':.gnomish-task/state.json')
        def frozen = branch()

        when: 'a second pickup, still under the hold'
        held('container', 'box-b', recognise('container'))

        then: 'exactly one more unverified snapshot, on the previous registered commit, and the state file unchanged'
        heldStageMoved('container', frozen, 'build', 0)
        stateFile() == gitOutput(clone, 'rev-parse', created + ':.gnomish-task/state.json')
        stateAt(REGISTER).attempts().isEmpty()
        requests() == ['start -'] * 2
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
        def state = stateFile()
        def attemptCommit = recognise(mode).attemptCommit()

        when: 'a second pickup, still under the hold'
        held(mode, 'box-b', recognise(mode))

        then: 'it moves nothing on either medium: no snapshot, no record'
        branch() == frozen
        stateFile() == state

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
}
