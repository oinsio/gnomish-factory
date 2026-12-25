package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.check.ShellCommandCheckRunner
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTrackerHarness
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.app.take.AbortFuse
import com.github.oinsio.gnomish.app.take.AbortHandler
import com.github.oinsio.gnomish.app.take.DaemonConditionKind
import com.github.oinsio.gnomish.app.take.RecordedStateRead
import com.github.oinsio.gnomish.app.take.TakeCrashAbort
import com.github.oinsio.gnomish.app.take.TakeQuarantinePark
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.app.workspace.RecordedAttemptCommitWorkspace
import com.github.oinsio.gnomish.app.workspace.fake.ClosedRounds
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.VerdictAnswer
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskRefusedException
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.sandbox.environment.GuardImageAvailability
import com.github.oinsio.gnomish.sandbox.environment.OwnershipMode
import com.github.oinsio.gnomish.sandbox.environment.StampFixture
import com.github.oinsio.gnomish.testfixtures.TestLaws
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit
import spock.lang.IgnoreIf
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * FR14 of harden-verification-integrity, design D17 as amended 2026-12-02 and D13, on a real Docker
 * daemon and a bare origin: the runtime-disk refusal met in mid-run, before the verification box of
 * a round already registered. The dying instance's round runs in a real box to its production close;
 * its verification box is then asked of a runtime whose free space the host's thresholds refuse (a
 * free-bytes share of 100 % — the same task, tenure and support construction, only the threshold
 * switched). The refusal leaves the production command runner unwrapped and the claimed run ends on
 * the typed precondition result; the next instance's pickup, with room again, re-verifies the same
 * attempt commit in a verification box of its own, with no new round. The engine's catch-alls between
 * the runner and the dispatch are pinned by {@code RuntimeDiskRefusalPassThroughSpec}.
 */
@Timeout(value = 600, unit = TimeUnit.SECONDS)
@IgnoreIf(value = {
    !GuardImageAvailability.available()
},
reason = 'Docker daemon or guard image unavailable — Docker is a dev/CI prerequisite for the container E2E layer')
class RuntimeDiskMidRunE2ESpec extends Specification {

    private static final InstanceId INSTANCE = new InstanceId('gnomish-factory', 'rdmid1')

    @TempDir
    Path tempDir

    BoxLifecycleWorld world

    def setup() {
        world = new BoxLifecycleWorld(tempDir, "RD-MID-${System.nanoTime() % 100000}").created()
    }

    def cleanup() {
        ContainerE2eDocker.removeTaskObjects(world.taskId)
    }

    // Scenario: serve/factory-serve / A full runtime met in mid-run leaves the round resumable
    def "FR14: a full runtime before the verification box keeps the round box, burns nothing, and the next pickup re-verifies"() {
        given: 'a round registered: its snapshot harvested, its box stopped by the close'
        world.opened('echo done > output.txt')
        world.closed()
        def snapshot = world.tip()
        def roundBox = world.box
        def attempts = world.dying.readRecordedTask().stateOrStart(StartStates.declaring(BoxLifecycleWorld.STAGE)).attempts().size()
        def tracker = claimed()

        and: "the verification box asked of a runtime the host's thresholds find full"
        def full = ContainerSupportFixture.direct(world.cloneDir, world.taskId,
                world.sandboxWith(Duration.ofDays(7), 100), world.factory, OwnershipMode.TRACKED, StampFixture.HELD)

        when: 'the attempt commit is verified'
        ShellCheckRounds.run(runnerOver(full, null), VerifyChecks.command('true'),
                new RecordedAttemptCommitWorkspace(ClosedRounds.at(snapshot)))

        then: 'the runner lets the typed refusal through, and no verification box exists'
        def refused = thrown(RuntimeDiskRefusedException)
        ContainerE2eDocker.taskObjects(world.taskId + '-v').isEmpty()

        when: 'the claimed run ends on it'
        def states = new RecordedStateRead(TaskGitFixture.real().store())
        def result = new ClaimedRunFailureDispatch(new TakeCrashAbort(new AbortFuse(new AbortHandler(tracker, new VirtualClock()), 3), states),
                new TakeQuarantinePark(states), ProviderHoldFixture.recorder(tracker, new VirtualClock()))
                .onFailure(new TakeOrder(new RunOrder(world.cloneDir, null, new PipelineDefinition('1', new AutonomyLimits(3), []), false),
                tracker.fetchTask(ref()), tracker, INSTANCE), refused)

        then: 'an unmet operator precondition, not a check that could not be verified'
        result instanceof TakeResult.OperatorPreconditionUnmet
        ((TakeResult.OperatorPreconditionUnmet) result).kind() == DaemonConditionKind.RUNTIME_DISK

        and: 'the round box is kept: present and stopped'
        world.kept()
        world.box == roundBox

        and: 'no attempt burned, no state written, no escalation: released plain'
        world.tip() == snapshot
        world.dying.readRecordedTask().stateOrStart(StartStates.declaring(BoxLifecycleWorld.STAGE)).attempts().size() == attempts
        tracker.fetchTask(ref()).abortFacts().count() == 0
        !(tracker.fetchTask(ref()).state() instanceof TrackerTaskState.AwaitingHuman)

        when: 'the next pickup, with room again'
        def next = ContainerSupportFixture.direct(world.cloneDir, world.taskId, world.sandbox, world.factory,
                OwnershipMode.TRACKED, BoxLifecycleWorld.NEXT_TENURE)
        def pending = ContainerResumePreparation.prepare(next, false, new Position.AtStage(BoxLifecycleWorld.STAGE), world.taskId)
        def checks = next.pieces(pending, TestLaws.empty()).checkEnvironments()
        def verified = ShellCheckRounds.answerOf(ShellCheckRounds.run(
                        new ShellCommandCheckRunner(new VirtualClock()).withEnvironments(checks), VerifyChecks.command('test -f output.txt'),
                        new RecordedAttemptCommitWorkspace(ClosedRounds.at(pending.attemptCommit()))))
        def verificationBox = ContainerE2eDocker.taskObjects(world.taskId + '-v')
        def roundBoxes = ContainerE2eDocker.named('box', world.taskId)
        checks.chainEnded(new AttemptKey(world.taskId, BoxLifecycleWorld.STAGE, 0))

        then: 'it re-verifies the same attempt commit, in a verification box of its own, and runs no new round'
        pending.attemptCommit() == snapshot
        verified instanceof VerdictAnswer.Sarif && (verified as VerdictAnswer.Sarif).results().isEmpty()
        !verificationBox.isEmpty()
        roundBoxes.endsWith('-none')
        world.tip() == snapshot

        and:
        world.secondPassIsNoOp()
    }

    private TaskRef ref() {
        new TaskRef(world.taskId)
    }

    private InMemoryTracker claimed() {
        def tracker = new InMemoryTracker()
        new InMemoryTrackerHarness(tracker).seed(ref(),
                new TaskSnapshot(world.taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body')),
                new TrackerTaskState.Ready(), AbortFacts.none())
        tracker.claim(ref(), INSTANCE.value())
        tracker
    }

    private static ShellCommandCheckRunner runnerOver(ContainerRunSupport support, pending) {
        new ShellCommandCheckRunner(new VirtualClock()).withEnvironments(support.pieces(pending, TestLaws.empty()).checkEnvironments())
    }
}
