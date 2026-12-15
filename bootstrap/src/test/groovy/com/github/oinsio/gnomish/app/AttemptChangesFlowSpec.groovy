package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.check.http.HttpRunContext
import com.github.oinsio.gnomish.adapter.git.GitAttemptChanges
import com.github.oinsio.gnomish.adapter.git.LocalBoxEnvironment
import com.github.oinsio.gnomish.adapter.git.RemoteAttemptDelivery
import com.github.oinsio.gnomish.adapter.git.RoundBox
import com.github.oinsio.gnomish.adapter.git.SandboxRoundEnvironmentSource
import com.github.oinsio.gnomish.app.port.agent.AnswerFileReading
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.app.port.git.AttemptChanges
import com.github.oinsio.gnomish.app.port.git.AttemptChangesSource
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.app.port.git.PendingVerification
import com.github.oinsio.gnomish.app.port.git.RunRound
import com.github.oinsio.gnomish.app.port.run.SandboxRunPieces
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.PendingTurn
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskProbe
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.verification.ChangeKind
import com.github.oinsio.gnomish.domain.verification.ChangedPath
import com.github.oinsio.gnomish.testfixtures.TestLaws
import java.nio.file.Files

/**
 * FR3, FR4, NFR-R2 of harden-verification-integrity (design D2 as amended 2026-12-04, D8 row {@code
 * AttemptChangesSource}): the run's one attempt-changes source is built by {@link
 * ExecutorAdapterSelector#stageRounds} over the run's round cell on either branch medium — the
 * git-mode host run and a box run, each through its production owners, on a real bare origin — and,
 * while a check round runs, reads the attempt the round's snapshot names against the task base. A
 * resumed run, whose cell the assembly restores from the interrupted verification, reads the same
 * range by the same read; the in-place run has no range.
 */
class AttemptChangesFlowSpec extends PendingRoundFlowSpecBase {

    String base
    List<AttemptChanges> seen = []

    def setup() {
        base = gitOutput(clone, 'rev-parse', 'HEAD')
        script([completedAnswer()])
    }

    /** Samples the run's source each time the engine's port runs a check round. */
    @Override
    protected StageExecutor enginePort(ExecutorAdapterSelector.StageRounds stageRounds) {
        // The gnome's file, left in the host run's task worktree before its round: the snapshot carries it.
        def worktree = tempDir.resolve('worktree')
        if (Files.isDirectory(worktree)) {
            Files.writeString(worktree.resolve('output.txt'), 'done\n')
        }
        def port = stageRounds.port()
        [
            execute: { StageExecutor.Request request ->
                if (request.check() != null) {
                    seen << stageRounds.attemptChanges().current()
                }
                port.execute(request)
            },
            poll : { StageExecutor.Request request, PendingTurn turn ->
                port.poll(request, turn)
            }
        ] as StageExecutor
    }

    private ExecutorAdapterSelector.StageRounds stageRoundsOf(ManualRunAssembly assembly) {
        def definition = pipeline()
        def binding = LawBinding.workingTree(clone)
        def described = assembly.describe(new RunOrder(clone, null, definition, false), new DescribeMedium.Host(clone),
                [], RunLaw.open(binding)) as DescribedLaw
        def childEnv = assembly.checks.childEnv(assembly.sandboxProperties.envPassthrough(), definition, [])
        ExecutorAdapterSelector.stageRounds(assembly, childEnv, LAW, described, definition, HttpRunContext.none(),
                RunLaw.open(binding).pinCheck())
    }

    private static PendingVerification interrupted(String attempt) {
        new PendingVerification(attempt, 'build', 0, RoundToken.of('0a1b2c'), RoundClose.VERIFIABLE,
                new AnswerFileReading.Absent(), attempt, [attempt])
    }

    /** The one check round's reading: a listing whose attempt is the round's registered snapshot. */
    private AttemptChanges.Listed listedAtCheck() {
        assert seen.size() == 1
        assert seen[0] instanceof AttemptChanges.Listed
        def listed = seen[0] as AttemptChanges.Listed
        assert listed.range().base().hex() == base
        assert subjectOf(clone, listed.range().attempt().hex()).startsWith('gnomish: snapshot build#0')
        listed
    }

    def "FR3, FR4: a git-mode host run's check round reads its snapshot against the task base, and a resume reads the same"() {
        when: 'the gnome leaves one file in the task worktree, which the snapshot carries'
        def outcome = runHost()

        then:
        outcome instanceof TaskOutcome.Completed
        def listed = listedAtCheck()
        listed.paths() == [
            new ChangedPath('output.txt', ChangeKind.ADDED)
        ]
        listed.changedLines() == 1

        when: 'a resume assembles a new run over the interrupted verification of that snapshot'
        def resumed = newAssembly(FakeAgentSupport.propertiesFor('plain-round'), VirtualTimeEquipment.on(new VirtualClock()))
                .withHostGitPush(TaskGitFixture.real(runner).midRoundPush(),
                RunRound.of(clone, interrupted(listed.range().attempt().hex())))

        then: 'its source, over the restored cell, reads the same range'
        stageRoundsOf(resumed).attemptChanges().current() == listed
    }

    def "FR3, FR4: a box run's check round reads the harvested snapshot against the task base, and a resume reads the same"() {
        when:
        def outcome = runBox()

        then: 'the program leaves nothing of its own; the envelope is left out of the listing'
        outcome instanceof TaskOutcome.Completed
        def listed = listedAtCheck()
        listed.paths() == []
        listed.changedLines() == 0

        when: 'a resume builds the run\'s pieces over a new cell and the interrupted verification of that snapshot'
        def cell = new CurrentRound()
        def clock = new VirtualClock()
        def box = new LocalBoxEnvironment(clone, Files.createDirectories(tempDir.resolve('resume-box')))
        def roundBox = new RoundBox({ RoundToken served ->
            box
        }, runner, clone, TASK, cell)
        def pieces = new SandboxRunPieces(new SandboxRoundEnvironmentSource(roundBox, TestLaws.empty(), runner, clone, TASK, cell, clock),
                NoCommandCheckEnvironments.SOURCE, null, objects(), new RemoteAttemptDelivery(runner, clone, TASK), cell,
                interrupted(listed.range().attempt().hex()), RuntimeDiskProbe.noRuntime(), GitAttemptChanges.in(runner, clone))
        def resumed = newAssembly(FakeAgentSupport.propertiesFor('plain-round'), VirtualTimeEquipment.on(clock)).withSandbox(pieces)

        then:
        stageRoundsOf(resumed).attemptChanges().current() == listed
    }

    def "FR3, NFR-R2: the in-place run has no range"() {
        expect:
        stageRoundsOf(newAssembly()).attemptChanges().is(AttemptChangesSource.NONE)
        AttemptChangesSource.NONE.current() instanceof AttemptChanges.NoRange
    }
}
