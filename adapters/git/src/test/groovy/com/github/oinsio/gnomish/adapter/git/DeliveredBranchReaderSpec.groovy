package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.TrackerWrite
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolCall
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR10 of add-claim-heartbeat: {@link DeliveredBranchReader} recovers a delivered task's
 * pre-cleanup {@code task.json}/{@code state.json} from the commit preceding its {@code Completed}
 * cleanup commit (FR15 of add-git-workflow), so reconcile-on-resume can post the deferred finish
 * from the branch's own recorded delivery.
 */
class DeliveredBranchReaderSpec extends Specification implements BareGitRepoFixture, RegisteredBranchFixture {

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    Path cloneDir
    RegisteredClone registeredClone
    GitTaskRepository repository
    DeliveredBranchReader reader

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'clone')
        new File(cloneDir.toFile(), 'a.txt').text = 'first'
        runner.run(cloneDir, 'add', 'a.txt')
        runner.run(cloneDir, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit', '-m', 'init')
        registeredClone = RegisteredCloneFixture.registered(tempDir.resolve('home'), cloneDir)
        repository = new GitTaskRepository(runner, registeredClone, ClaimEpochSource.NONE, new VirtualClock())
        reader = new DeliveredBranchReader(runner, VirtualTimeGitRetries.gitInfrastructure())
    }

    private static TaskContext context(String taskId = 'PROJ-1') {
        new TaskContext(taskId, UntrustedText.tracker('Fix the thing'), UntrustedText.tracker('Body text'), [])
    }

    /** Persists one real round via GitAttemptPersistence so state.json exists, as a live task would. */
    private void persistOneRound(String taskId, TaskState state) {
        def worktree = registeredClone.worktrees().resolve(taskId)
        def persistence = HostRoundPersistence.over(runner, worktree, taskId, ClaimEpochSource.NONE)
        def trace = new ToolTrace(new AttemptKey(taskId, 'implement', 0),
                [
                    new ToolCall(0, 'bash', Instant.parse('2026-07-18T09:00:00Z'), Duration.ofMillis(50))
                ])
        persistence.persist(taskId, RoundStates.withRound(state, trace.key()), trace)
    }

    // FR10: a Completed branch's cleanup commit strips .gnomish-task/ from the tip, but the reader
    // recovers the delivered context + finalState from the cleanup commit's parent.
    def "reads the delivered context and final state from the pre-cleanup commit"() {
        given: 'a branch delivered via recordOutcome(Completed), whose tip no longer carries the files'
        repository.createTask(context('PROJ-1'), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), TaskState.atStageStart('implement'))
        def finalState = RoundStates.recorded('PROJ-1', 'implement', 0)
        persistOneRound('PROJ-1', finalState)
        repository.recordOutcome('PROJ-1', new TaskOutcome.Completed(finalState, FinalContextFixture.ANY), TrackerWrite.OWED)
        repository.finishCleanup('PROJ-1')
        assert runner.run(cloneDir, 'show', 'gnomish/PROJ-1:.gnomish-task/task.json').exitCode() != 0

        when:
        registerTip(cloneDir, 'PROJ-1')
        def delivered = reader.read(cloneDir, 'PROJ-1')

        then: 'the delivered identity and final state are recovered from history'
        delivered.context().taskId() == 'PROJ-1'
        delivered.context().title().forLog() == 'Fix the thing'
        delivered.finalState() == finalState
    }

    // FR10: a delivered branch reachable only via origin (narrow fetch, remote-tracking ref) is
    // recovered the same way — <ref>^ resolves against the remote-tracking ref just as it does
    // against a local one, so a fresh instance that never held the task can still reconcile it.
    def "recovers a delivered branch reachable only via origin (remote-tracking ref)"() {
        given: 'a delivered task pushed to a bare origin, and a fresh clone that lacks the branch locally'
        def bare = initBareRepo(tempDir, 'origin.git')
        FixtureGitConfig.addRemote(cloneDir, 'origin', bare.toString())
        runner.run(cloneDir, 'push', 'origin', 'HEAD:refs/heads/main')
        repository.createTask(context('PROJ-6'), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), TaskState.atStageStart('implement'))
        def finalState = RoundStates.recorded('PROJ-6', 'implement', 0)
        persistOneRound('PROJ-6', finalState)
        repository.recordOutcome('PROJ-6', new TaskOutcome.Completed(finalState, FinalContextFixture.ANY), TrackerWrite.OWED)
        repository.finishCleanup('PROJ-6')
        registerTip(registeredClone.worktrees().resolve('PROJ-6'), 'PROJ-6')
        runner.run(registeredClone.worktrees().resolve('PROJ-6'), 'push', 'origin', 'gnomish/PROJ-6', 'refs/gnomish-factory/PROJ-6')

        def observerClone = tempDir.resolve('observer-clone')
        seedClone(tempDir, bare.toString(), observerClone, '--branch', 'main', '--single-branch')

        when:
        def delivered = new DeliveredBranchReader(runner, VirtualTimeGitRetries.gitInfrastructure()).read(observerClone, 'PROJ-6')

        then: 'the delivered state is recovered via the remote-tracking ref, no local branch created'
        delivered.context().taskId() == 'PROJ-6'
        delivered.finalState() == finalState
        runner.run(observerClone, 'rev-parse', '--verify', '--quiet', 'refs/heads/gnomish/PROJ-6').exitCode() != 0
    }

    // FR10: a reconcile can only be asked for a task whose branch exists; a genuinely absent branch
    // is a defect surfaced as GitTaskRepositoryException, not a silent empty read.
    def "throws when no branch exists for the task"() {
        when:
        reader.read(cloneDir, 'NOPE-9')

        then:
        thrown(GitTaskRepositoryException)
    }

    // FR10, FR6 of fix-envelope-medium: the branch exists but nothing on it was ever delivered —
    // its tip carries no envelope and its history holds no cleanup commit, so there is no Completed
    // commit to locate. Surfaced as BranchStateFileMissingException, distinct from "branch not
    // found" and from a delivered branch whose files a later commit removed.
    def "throws BranchStateFileMissingException when no delivered commit can be located"() {
        given: 'a task branch that never carried an envelope and never saw a cleanup commit'
        assert runner.run(cloneDir, 'branch', 'gnomish/PROJ-2', 'HEAD').exitCode() == 0

        when:
        registerTip(cloneDir, 'PROJ-2')
        reader.read(cloneDir, 'PROJ-2')

        then:
        thrown(BranchStateFileMissingException)
    }

    // FR13 of tighten-spec-contract: delivery is read at the register; with none, nothing to recover.
    def "throws BranchStateFileMissingException when the task has no factory register"() {
        given: 'a Completed branch the register never named'
        repository.createTask(context('PROJ-5'), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), TaskState.atStageStart('implement'))
        repository.recordOutcome('PROJ-5', new TaskOutcome.Completed(TaskState.atStageStart('implement'), FinalContextFixture.ANY), TrackerWrite.OWED)
        assert runner.run(cloneDir, 'update-ref', '-d', 'refs/gnomish-factory/PROJ-5').exitCode() == 0

        when:
        reader.read(cloneDir, 'PROJ-5')

        then:
        def missing = thrown(BranchStateFileMissingException)
        missing.message.contains('no factory register')
    }

    // FR6 of fix-envelope-medium: a delivered branch that gained commits after its cleanup commit
    // still reports the state it delivered — the reader locates the cleanup commit in history and
    // reads its parent, rather than assuming the tip's parent is the Completed commit.
    // Scenario: tracker/tracker-take / Delivered state survives commits after cleanup
    // Scenario: tracker/tracker-take / The delivered state never comes from a commit after the cleanup
    def "reads the delivered state from the Completed commit when the branch gained commits after cleanup"() {
        given: 'a delivered branch whose cleanup commit is no longer the tip'
        repository.createTask(context('PROJ-3'), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), TaskState.atStageStart('implement'))
        def finalState = RoundStates.recorded('PROJ-3', 'implement', 0)
        persistOneRound('PROJ-3', finalState)
        repository.recordOutcome('PROJ-3', new TaskOutcome.Completed(finalState, FinalContextFixture.ANY), TrackerWrite.OWED)
        repository.finishCleanup('PROJ-3')
        registerTip(cloneDir, 'PROJ-3')
        commit(registeredClone.worktrees().resolve('PROJ-3'), 'later.txt', 'work landed after the cleanup')

        when:
        def delivered = reader.read(cloneDir, 'PROJ-3')

        then: 'the delivered identity and final state come from the located Completed commit'
        delivered.context().taskId() == 'PROJ-3'
        delivered.finalState() == finalState
    }

    // FR6 of fix-envelope-medium: on a CompletedUncleaned tip the Completed envelope is still at
    // the tip, so that is where the delivered state is read — never at a parent, which carries the
    // state of the round before the outcome commit.
    // Scenario: tracker/tracker-take / Delivered state is read at the tip while the envelope is still there
    def "reads at the tip when the tip still carries the envelope"() {
        given: 'a Completed tip whose cleanup commit never landed, carrying a state its parent lacks'
        repository.createTask(context('PROJ-4'), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), TaskState.atStageStart('implement'))
        persistOneRound('PROJ-4', TaskState.atStageStart('implement'))
        def deliveredState = TaskState.atStageStart('review')
        repository.recordOutcome('PROJ-4', new TaskOutcome.Completed(deliveredState, FinalContextFixture.ANY), TrackerWrite.OWED)
        // A registered Completed tip whose state its parent lacks: written and registered by hand,
        // since every factory writer restores the state file from the register before it stages.
        StateFileWrite.write(runner, registeredClone.worktrees().resolve('PROJ-4'), 'PROJ-4', deliveredState, TaskLifecycleEvent.COMPLETED)
        commitAll(registeredClone.worktrees().resolve('PROJ-4'), 'completed state')
        assert runner.run(cloneDir, 'show', 'gnomish/PROJ-4:.gnomish-task/task.json').exitCode() == 0

        when:
        registerTip(cloneDir, 'PROJ-4')
        def delivered = reader.read(cloneDir, 'PROJ-4')

        then: 'the delivered state is the one recorded at the tip, not the previous round\'s at tip^'
        delivered.context().taskId() == 'PROJ-4'
        delivered.finalState() == deliveredState
    }
}
