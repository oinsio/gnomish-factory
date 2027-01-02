package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper
import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.*
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.gitobjects.CommitIdentity
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR6, NFR-C1 of add-decision-arbiter (design D12): the decision commit lands the stage's consult
 * count with the attempt-counter reset, and both persistence media — the host worktree
 * ({@link GitTaskRepository}) and the bare objects ({@link GitObjectsTaskRepository}) — write the same
 * state for the same append, so a resume on either reads back the count the wall compares with.
 */
class DecisionConsultCountMediaSpec extends Specification implements BareGitRepoFixture {

    private static final String STATE = '.gnomish-task/state.json'

    @TempDir
    Path tempDir

    /** A stage that asked, was consulted twice and quality-failed once. */
    private static TaskState consulted() {
        def asking = AttemptRecords.of(0, AttemptRecord.Result.QUALITY_FAILURE, Instant.EPOCH, [], ExecutorUsage.none(), [],
        Stop.none())
        new TaskState(new Position.AtStage('implement'), StageVisit.first(), 1, [asking], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 2)
    }

    private static TaskContext context() {
        new TaskContext('PROJ-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), [])
    }

    private static Decision decision() {
        new Decision('keep it', 'implement', 'claude@built-in', null, DecisionScope.TASK)
    }

    private static TaskState read(String json) {
        StateJsonMapper.fromDto(StateJsonMapper.readDto(UntrustedText.branchDocument(json)))
    }

    /** The host medium's tip state after the decision append. */
    private String hostAppend() {
        def runner = new GitProcessRunner()
        Path cloneDir = initWorkingRepo(tempDir, 'clone')
        Files.writeString(cloneDir.resolve('a.txt'), 'first')
        commitAll(cloneDir, 'init')
        RegisteredClone registered = RegisteredCloneFixture.registered(tempDir.resolve('home'), cloneDir)
        def repository = new GitTaskRepository(runner, registered, ClaimEpochSource.NONE, new VirtualClock())
        repository.createTask(context(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), consulted())
        repository.apply('PROJ-1', new RunCommand.ArbiterDecided(decision(), RuleFreeLaw.DEFINITION))
        gitOutput(registered.worktrees().resolve('PROJ-1'), 'show', 'HEAD:' + STATE)
    }

    /** The bare-object medium's tip state after the same append. */
    private String objectsAppend() {
        Path work = initWorkingRepo(tempDir, 'seed-work')
        Files.writeString(work.resolve('a.txt'), 'first')
        commitAll(work, 'init')
        Path bareDir = initBareRepo(tempDir, 'origin.git')
        addRemote(work, 'origin', bareDir.toString())
        gitOutput(work, 'push', 'origin', 'HEAD:refs/heads/base')
        def repository = new GitObjectsTaskRepository(
                GitObjects.open(bareDir, Files.createDirectories(tempDir.resolve('index'))), new GitProcessRunner(), bareDir,
                new CommitIdentity('gnomish-factory', 'gnomish-factory@localhost'),
                Clock.fixed(Instant.ofEpochSecond(1_700_000_000L), ZoneOffset.UTC),
                ClaimEpochSource.NONE)
        repository.createTask(context(), TaskStart.commit(bareDir, 'refs/heads/base'),
                new BasePin('base', BaseRefKind.BRANCH, BaseRule.EXPLICIT_ARGUMENT), consulted())
        repository.apply('PROJ-1', new RunCommand.ArbiterDecided(decision(), RuleFreeLaw.DEFINITION))
        gitOutput(bareDir, 'show', 'refs/heads/gnomish/PROJ-1:' + STATE)
    }

    // NFR-C1, D12: the decision commit carries the reset and the count together, identically on both media
    def "D12: the decision commit's state carries the consult count beside the reset, alike on both media"() {
        when:
        def host = hostAppend()
        def objects = objectsAppend()

        then: 'each medium recorded the reset state with the count'
        read(host) == consulted().decided()
        read(host).consultsUsed() == 2
        read(host).attempts().isEmpty()

        and: 'the two media wrote the same state'
        read(objects) == read(host)
    }
}
