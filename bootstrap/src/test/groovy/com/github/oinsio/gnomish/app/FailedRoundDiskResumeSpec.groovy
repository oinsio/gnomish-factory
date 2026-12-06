package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.RoundSubject
import com.github.oinsio.gnomish.app.PendingRoundKills.Kill
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.app.take.DaemonConditionKind
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.EngineEvent
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.port.DiskHeadroom
import com.github.oinsio.gnomish.domain.engine.port.DiskThresholds
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskProbe
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskRefusedException
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorDeclaration
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Sandbox
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.testfixtures.standin.StandIn

/**
 * FR15 of harden-verification-integrity, design D17 as amended 2026-12-04, on a real bare origin in
 * container mode (the box runs daemon-free, the round source, its snapshots and the container
 * persistence are the production owners, {@link PendingRoundResumeSpecBase}): a round that ends with a
 * failed result while the run's free-space probe reads under the thresholds is not recorded — the
 * engine leaves with the runtime-disk refusal, the classifier the claimed-run dispatch asks names it
 * the {@code RUNTIME_DISK} precondition, nothing is escalated and no attempt is burned — and the next
 * pickup, with room again, takes the shape a kill before the round's state commit leaves: a check
 * failure re-verifies the same attempt commit with no new round, an executor failure runs the round
 * again under the same attempt number. A second recovery pass changes nothing.
 */
class FailedRoundDiskResumeSpec extends PendingRoundResumeSpecBase {

    static final DiskHeadroom FULL = new DiskHeadroom(10, 1000, 900, 1000, DiskThresholds.DEFAULTS)

    /** The file the stage's one {@code files-exist} check requires in the attempt commit. */
    String required = 'seed.txt'

    int fullReads = 0

    /** The first instance's death: its run's probe reads a runtime the thresholds find full. */
    Kill fullRuntime() {
        new Kill(disk: {
            ->
            fullReads++
            FULL
        } as RuntimeDiskProbe)
    }

    @Override
    protected PipelineDefinition pipeline() {
        def stage = new StageDefinition('build', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.PROGRAM, '', [:],
        Sandbox.none(), 'acme'), 'instructions.md', [
            VerifyChecks.builtin('files', [files: [required]])
        ], new AutonomyLimits(1), AdvancementMode.AUTO)
        new PipelineDefinition('1', new AutonomyLimits(1), [stage], null, [
            new ExecutorDeclaration('acme', ExecutorDeclaration.Type.PROGRAM, [link.toString()], [:], [], [])
        ])
    }

    // Scenario: pipeline/stage-engine / A check that fails on a full disk burns no attempt
    def "FR15: a check failing on a full runtime is not recorded, and the next pickup verifies the same attempt commit again"() {
        given: 'the round completes; its one check requires a file the attempt commit lacks'
        required = 'absent.txt'
        script([completedAnswer()])
        def token = RoundToken.of(created)

        when: 'the first instance runs the round, its check fails, and the probe reads under the thresholds'
        instance('container', new RecordingEventListener(), null, 'box-a', fullRuntime())

        then: 'the run ends on the runtime-disk precondition, the probe asked once'
        def refused = thrown(RuntimeDiskRefusedException)
        OperatorPreconditionRefusals.kindOf(refused) == Optional.of(DaemonConditionKind.RUNTIME_DISK)
        fullReads == 1

        and: 'the round is not recorded: the register names its verifiable snapshot, no attempt burned'
        subjectsSince(created) == [
            RoundSubject.snapshot('build', 0, token)
        ]
        gitOutput(clone, 'rev-parse', REGISTER) == tip()
        stateAt(REGISTER).attempts().isEmpty()
        def snapshot = tip()

        when: 'the next pickup, with room again'
        def pending = recognise('container')
        def second = new RecordingEventListener()
        def outcome = instance('container', second, pending, 'box-b')

        then: 'it verifies the same attempt commit again: the executor is asked nothing more, the check runs once'
        pending.close() == RoundClose.VERIFIABLE
        pending.attemptCommit() == snapshot
        pending.token() == token
        requests() == ['start -']
        second.events.findAll {
            it instanceof EngineEvent.CheckFinished
        }.size() == 1

        and: 'the failure it reaches with room is a verdict: recorded, one attempt burned, under the same token'
        outcome instanceof TaskOutcome.Escalated
        (outcome as TaskOutcome.Escalated).report() instanceof EscalationReport.AttemptsExhausted
        with(stateAt(REGISTER).attempts()) {
            size() == 1
            it[0].result() == AttemptRecord.Result.QUALITY_FAILURE
            it[0].roundToken() == token
        }

        and:
        secondPassChangesNothing()
    }

    // Scenario: pipeline/stage-engine / A round that fails on a full disk is run again
    def "FR15: a round whose executor failed/#failureClass on a full runtime is not recorded, and the next pickup runs it again under the same attempt number"() {
        given: 'the first round fails; the round run again completes'
        script([
            StandIn.data('executor-result#' + failureClass).trim(),
            completedAnswer()
        ])
        def token = RoundToken.of(created)

        when: 'the first instance runs the round, and the probe reads under the thresholds'
        instance('container', new RecordingEventListener(), null, 'box-a', fullRuntime())

        then: 'the run ends on the runtime-disk precondition, the probe asked once'
        def refused = thrown(RuntimeDiskRefusedException)
        OperatorPreconditionRefusals.kindOf(refused) == Optional.of(DaemonConditionKind.RUNTIME_DISK)
        fullReads == 1

        and: 'the round is not recorded: the register names its unverified snapshot, no attempt burned'
        subjectsSince(created) == [
            RoundSubject.unverifiedSnapshot('build', 0, token)
        ]
        gitOutput(clone, 'rev-parse', REGISTER) == tip()
        stateAt(REGISTER).attempts().isEmpty()

        when: 'the next pickup, with room again'
        def pending = recognise('container')
        def second = new RecordingEventListener()
        def outcome = instance('container', second, pending, 'box-b')

        then: 'no verification is pending, and the round runs again under the same attempt number'
        pending == null
        requests() == ['start -', 'start -']
        finished(second).key().attempt() == 0

        and: 'it closes and passes as round 0'
        outcome instanceof TaskOutcome.Completed
        with(stateAt(REGISTER).attempts()) {
            size() == 1
            it[0].round() == 0
            it[0].result() == AttemptRecord.Result.PASSED
        }

        and:
        secondPassIsNoOp('container')

        where:
        failureClass << [
            'quality',
            'infrastructure',
            'limit'
        ]
    }

    /**
     * A second recovery pass over the recorded failure changes nothing (crash-consistency item 8): no
     * verification is pending, the engine re-escalates from the record, the executor and the checks are
     * asked nothing, and the branch, its register and origin stay where they were.
     */
    private void secondPassChangesNothing() {
        def before = [
            tip(),
            gitOutput(clone, 'rev-parse', REGISTER),
            originTip(),
            requests()
        ]
        def pending = recognise('container')
        def listener = new RecordingEventListener()
        def outcome = instance('container', listener, pending, 'box-again')
        assert pending == null
        assert outcome instanceof TaskOutcome.Escalated
        assert [
            tip(),
            gitOutput(clone, 'rev-parse', REGISTER),
            originTip(),
            requests()
        ] == before
        assert listener.events.findAll {
            it instanceof EngineEvent.ExecutionFinished || it instanceof EngineEvent.CheckFinished
        }.isEmpty()
    }
}
