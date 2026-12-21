package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.spi.ILoggingEvent
import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * M1, UX1, UX3 of fix-lifecycle-push, against a real bare-repo origin: a task driven to
 * {@code Completed} through the production wiring of either mode — host ({@code GitTaskStore} over
 * a worktree) or sandboxed ({@code GitObjectsTaskRepository} over bare objects) — ends with the
 * origin tip equal to the local branch tip, cleanup at the tip, and not one manual push anywhere in
 * the drive. A run in a clone with no origin at all stays entirely silent.
 */
class LifecyclePushIntegrationSpec extends Specification implements LifecyclePushFixture {

    @TempDir
    Path tempDir

    def setup() {
        origin = initBareRepo(tempDir, 'origin.git')
        cloneDir = tempDir.resolve('clone')
        seedClone(tempDir, origin.toString(), cloneDir, '-q')
        Files.writeString(cloneDir.resolve('a.txt'), 'first')
        commitAll(cloneDir, 'init')
        git.run(cloneDir, 'push', '-q', 'origin', 'HEAD:refs/heads/main')
    }

    private String localTip() {
        gitOutput(cloneDir, 'rev-parse', "refs/heads/${BRANCH}")
    }

    /**
     * The production wiring of {@code mode} over {@code clone}: host is whatever {@code
     * GitTaskStore} hands a run out, sandbox is bare-object writes plus the same lifecycle
     * decorator {@code ContainerRunSupport} wraps them in.
     */
    private TaskLifecycleStore repositoryFor(String mode, Path clone) {
        if (mode == 'host') {
            return new GitTaskStore(git, ClaimEpochSource.NONE, VirtualTimeGitRetries.gitInfrastructure(), new VirtualClock()).taskRepository(
                    RegisteredCloneFixture.resolvedOrRegistered(tempDir.resolve("home-${clone.fileName}"), clone))
        }
        Path indexDir = tempDir.resolve("index-${clone.fileName}")
        Files.createDirectories(indexDir)
        def bare = new GitObjectsTaskRepository(GitObjects.open(clone.resolve('.git'), indexDir), new GitProcessRunner(), clone, new VirtualClock(Instant.parse('2026-01-01T00:00:00Z')), ClaimEpochSource.NONE)
        new PushBestEffortTaskLifecycleStore(bare, git, clone, VirtualTimeGitRetries.gitInfrastructure(), new VirtualClock())
    }

    // Scenario: git/git-task-persistence / Cleanup works after dispose
    // Scenario: git/git-task-persistence / Completion reaches origin without human involvement
    def "M1: a task driven to Completed in #mode mode leaves origin at the local tip, with no manual push"() {
        given:
        def repository = repositoryFor(mode, cloneDir)

        when: 'the whole lifecycle runs — creation, then the terminal outcome and its cleanup commit'
        repository.createTask(new TaskContext(TASK_ID, UntrustedText.tracker('Fix it'), UntrustedText.tracker('Body'), []), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        def tipAfterStart = remoteTip()
        repository.apply(TASK_ID, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY)), TrackerWrite.OWED))
        repository.finishCleanup(TASK_ID)

        then: 'the creation commit was already on origin before the task ever ended'
        tipAfterStart.isPresent()

        and: 'origin now holds exactly the local tip'
        remoteTip() == Optional.of(localTip())

        and: 'UX1: that tip is the cleanup commit — the PR diff carries no .gnomish-task files'
        gitOutput(cloneDir, 'log', '-1', '--format=%s', "refs/heads/${BRANCH}") == ServiceCommitMessages.subject(TaskLifecycleEvent.CLEANUP)
        gitOutput(cloneDir, 'ls-tree', '--name-only', "refs/heads/${BRANCH}") == 'a.txt'

        where:
        mode << ['host', 'sandbox']
    }

    // FR10 of harden-task-branch-contract, FR1 of fix-lifecycle-push: the Completed outcome commit
    //     and its cleanup commit are two lifecycle operations — the terminal tracker write runs
    //     between them — so each is delivered by its own push, through the production wiring of
    //     either mode. (F3 of tighten-spec-contract: replaces the one-push feature that a mock
    //     delegate landing both commits at once had pinned.)
    // Scenario: git/git-task-persistence / Completion pushes around the tracker write
    def "FR10: in #mode mode the outcome commit is on origin before the tracker write, the cleanup commit after it"() {
        given:
        def repository = repositoryFor(mode, cloneDir)
        repository.createTask(new TaskContext(TASK_ID, UntrustedText.tracker('Fix it'), UntrustedText.tracker('Body'), []), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))

        when: 'the outcome is recorded — the point at which the terminal tracker write is signalled'
        repository.apply(TASK_ID, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY)), TrackerWrite.OWED))
        def outcomeCommit = localTip()
        def originAtTrackerWrite = remoteTip()

        and: 'the tracker write has landed and the destructive last step runs'
        repository.finishCleanup(TASK_ID)

        then: 'origin already held the outcome commit when the tracker write would run'
        originAtTrackerWrite == Optional.of(outcomeCommit)

        and: 'the cleanup commit is a second commit, delivered by its own push'
        localTip() != outcomeCommit
        gitOutput(cloneDir, 'rev-parse', "refs/heads/${BRANCH}^") == outcomeCommit
        remoteTip() == Optional.of(localTip())
        gitOutput(cloneDir, 'log', '-1', '--format=%s', "refs/heads/${BRANCH}") == ServiceCommitMessages.subject(TaskLifecycleEvent.CLEANUP)

        where:
        mode << ['host', 'sandbox']
    }

    // Scenario: git/git-task-persistence / Local-only runs stay silent
    def "UX3: a #mode run in a clone with no origin attempts no push and logs nothing"() {
        given: 'a clone with no origin remote at all'
        def local = initWorkingRepo(tempDir, 'local')
        Files.writeString(local.resolve('a.txt'), 'first')
        commitAll(local, 'init')
        def repository = repositoryFor(mode, local)

        when:
        List<ILoggingEvent> events = capture {
            repository.createTask(new TaskContext(TASK_ID, UntrustedText.tracker('Fix it'), UntrustedText.tracker('Body'), []),
            TaskStart.commit(local, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD),
            StartStates.at('implement'))
            repository.apply(TASK_ID, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY)), TrackerWrite.OWED))
            repository.finishCleanup(TASK_ID)
        }

        then:
        noExceptionThrown()
        events.isEmpty()

        and: 'the work is still durably recorded locally — durability never depended on the push'
        gitOutput(local, 'log', '-1', '--format=%s', "refs/heads/${BRANCH}") == ServiceCommitMessages.subject(TaskLifecycleEvent.CLEANUP)

        where:
        mode << ['host', 'sandbox']
    }
}
