package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.GitAttemptPersistence
import com.github.oinsio.gnomish.adapter.git.GitTaskRepository
import com.github.oinsio.gnomish.adapter.git.HostRoundPersistence
import com.github.oinsio.gnomish.adapter.git.PlumbingCommitFixture
import com.github.oinsio.gnomish.adapter.git.SeededCloneFixture
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.adapter.pipeline.TrackerValidatorStub
import com.github.oinsio.gnomish.app.git.TaskWorktreePath
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.ToolCall
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import org.springframework.boot.DefaultApplicationArguments
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR13, FR14, M3 of add-git-workflow (task 6.4): {@code status}/{@code usage} leave the clone
 * unchanged except the explicit narrow fetch. Builds a task branch on a separate bare "origin"
 * only — never fetched into the clone up front (mirrors {@code TaskBranchLocatorSpec}'s
 * single-branch clone setup) — so invoking {@link StatusCommand}/{@link UsageCommand} genuinely
 * exercises the narrow-fetch code path in {@code TaskBranchLocator}, not a vacuous no-op.
 *
 * <p>Before/after snapshot covers: current branch, HEAD sha, working-copy porcelain status, the
 * local branch list, and the worktree list. The only permitted mutation is the appearance of the
 * {@code refs/remotes/origin/gnomish/<task>} tracking ref.
 *
 * <p>FR15 of fix-torn-pair-read (design D13): a branch origin carries and the fetch cannot deliver is
 * shown from the clone's earlier copy, with a line that says so.
 */
class StatusUsageReadOnlySpec extends Specification implements SeededCloneFixture, StdoutCaptureFixture, PlumbingCommitFixture {

    @TempDir
    Path tempDir

    Path bareOrigin
    Path clone

    def setup() {
        bareOrigin = initBareRepo(tempDir, 'origin.git')
        def seed = initWorkingRepo(tempDir, 'seed')
        commit(seed, 'seed.txt', 'seed content')
        addRemote(seed, 'origin', bareOrigin.toString())
        gitOutput(seed, 'push', 'origin', 'HEAD:refs/heads/main')

        buildTaskBranch(RegisteredCloneFixture.registered(tempDir.resolve('task-build'), seed), 'PROJ-1')
        gitOutput(seed, 'push', 'origin', 'gnomish/PROJ-1', 'refs/gnomish-factory/PROJ-1')

        clone = seedClone(tempDir, bareOrigin.toString(), tempDir.resolve('clone'), '--branch', 'main', '--single-branch')
        registeredClone = RegisteredCloneFixture.registered(tempDir.resolve('home'), clone)
    }

    /** Builds {@code gnomish/PROJ-1} with one round, in a throwaway factory home of its own. */
    private void buildTaskBranch(RegisteredClone seed, String taskId) {
        Path repo = seed.clonePath()
        new GitTaskRepository(runner, seed, ClaimEpochSource.NONE, new VirtualClock()).createTask(
                new TaskContext(taskId, UntrustedText.tracker('Fix the thing'), UntrustedText.tracker('Body'), []), TaskStart.commit(repo, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        def worktree = TaskWorktreePath.resolve(seed, taskId)
        def trace = new ToolTrace(new AttemptKey(taskId, 'implement', 0), [
            new ToolCall(0, 'bash', Instant.parse('2026-07-18T09:00:00Z'), Duration.ofMillis(100))
        ])
        def passed = round(taskId, 'implement', 0, AttemptRecord.Result.PASSED, 500, 100)
        def state = StartStates.at('implement').recordUnburnedRound(passed, ExecutorVersions.none())
        HostRoundPersistence.over(runner, worktree, taskId, ClaimEpochSource.NONE).persist(taskId, RoundStates.withRound(state, trace.key()), trace)
    }

    private Map snapshot() {
        [
            branch : gitOutput(clone, 'symbolic-ref', '--short', 'HEAD'),
            head : gitOutput(clone, 'rev-parse', 'HEAD'),
            porcelain : gitOutput(clone, 'status', '--porcelain'),
            localRefs : gitOutput(clone, 'for-each-ref', '--format=%(objectname) %(refname)', 'refs/heads/'),
            worktrees : gitOutput(clone, 'worktree', 'list', '--porcelain'),
        ]
    }

    private boolean trackingRefExists() {
        gitExitCode(clone, 'rev-parse', '--verify', '--quiet', 'refs/remotes/origin/gnomish/PROJ-1') == 0
    }

    // FR13, M3: status against a branch not yet fetched locally exercises the narrow-fetch path
    // and mutates nothing else in the clone.
    // Scenario: cli/task-inspection / Narrow fetch only
    def "M3, FR13: gnomish status on a not-yet-fetched task branch only creates the tracking ref"() {
        given:
        assert !trackingRefExists()
        def before = snapshot()
        def args = new DefaultApplicationArguments('status', '--dir=' + clone, 'PROJ-1')

        when:
        def output = captureStdout {
            new StatusCommand(TaskGitFixture.realClaimless(), RegisteredCloneFixture.scope(registeredClone), liveConsole(), TrackerValidatorStub.plainSource()).run(args)
        }

        then: 'the fetch path was actually exercised, not vacuously true'
        trackingRefExists()
        output.contains('Task: PROJ-1')

        and: 'nothing else in the clone changed'
        def after = snapshot()
        after.branch == before.branch
        after.head == before.head
        after.porcelain == before.porcelain
        after.localRefs == before.localRefs
        after.worktrees == before.worktrees
    }

    // FR14, M3: same guarantee for usage.
    // Scenario: cli/task-inspection / Narrow fetch only
    def "M3, FR14: gnomish usage on a not-yet-fetched task branch only creates the tracking ref"() {
        given:
        assert !trackingRefExists()
        def before = snapshot()
        def args = new DefaultApplicationArguments('usage', '--dir=' + clone, 'PROJ-1')

        when:
        def output = captureStdout {
            new UsageCommand(TaskGitFixture.realClaimless(), RegisteredCloneFixture.scope(registeredClone), liveConsole(), new VirtualClock()).run(args)
        }

        then:
        trackingRefExists()
        output.contains('implement')

        and:
        def after = snapshot()
        after.branch == before.branch
        after.head == before.head
        after.porcelain == before.porcelain
        after.localRefs == before.localRefs
        after.worktrees == before.worktrees
    }

    // FR13, M3: once the tracking ref already exists, status must not touch the clone at all —
    // not even a redundant fetch. FETCH_HEAD's mtime is the fetch fingerprint: unchanged means
    // git never ran a network operation the second time.
    def "M3, FR13: gnomish status on an already-fetched task branch performs zero mutation, not even a redundant fetch"() {
        given:
        fetchFromOrigin(clone, 'refs/heads/gnomish/PROJ-1:refs/remotes/origin/gnomish/PROJ-1')
        // The factory register comes with it, as an earlier touchpoint fetch lands it (design D13).
        fetchFromOrigin(clone, 'refs/gnomish-factory/PROJ-1:refs/gnomish-factory/PROJ-1')
        assert trackingRefExists()
        def trackingShaBefore = gitOutput(clone, 'rev-parse', 'refs/remotes/origin/gnomish/PROJ-1')
        def fetchHeadFile = clone.resolve('.git').resolve('FETCH_HEAD').toFile()
        def fetchHeadBefore = fetchHeadFile.exists() ? fetchHeadFile.lastModified() : -1L
        Thread.sleep(20)
        def before = snapshot()
        def args = new DefaultApplicationArguments('status', '--dir=' + clone, 'PROJ-1')

        when:
        captureStdout {
            new StatusCommand(TaskGitFixture.realClaimless(), RegisteredCloneFixture.scope(registeredClone), liveConsole(), TrackerValidatorStub.plainSource()).run(args)
        }

        then: 'no new fetch happened: FETCH_HEAD is untouched and the tracking ref sha is unchanged'
        (fetchHeadFile.exists() ? fetchHeadFile.lastModified() : -1L) == fetchHeadBefore
        gitOutput(clone, 'rev-parse', 'refs/remotes/origin/gnomish/PROJ-1') == trackingShaBefore

        and:
        def after = snapshot()
        after == before
    }

    // Scenario: git/git-task-persistence / An inspection shows the earlier copy of a branch the fetch did not deliver
    def "FR15: gnomish #command shows the earlier copy of a branch the fetch did not deliver, and says why"() {
        given: 'the clone holds an earlier copy of the branch, and origin has a later one'
        fetchFromOrigin(clone, 'refs/heads/gnomish/PROJ-1:refs/remotes/origin/gnomish/PROJ-1')
        fetchFromOrigin(clone, 'refs/gnomish-factory/PROJ-1:refs/gnomish-factory/PROJ-1')
        def earlier = gitOutput(clone, 'rev-parse', 'refs/remotes/origin/gnomish/PROJ-1')
        def seed = tempDir.resolve('seed')
        def later = plumbCommit(seed, 'refs/heads/gnomish/PROJ-1', 'later')
        gitOutput(seed, 'push', 'origin', later + ':refs/heads/gnomish/PROJ-1')

        and: 'a ref of no task names an object the clone does not hold, which fails every fetch'
        loseCommitOf(clone, 'refs/heads/unrelated')
        def before = snapshot()
        def logs = LogCaptureSupport.attach('com.github.oinsio.gnomish.adapter.git.UnrefreshedTrackingRead')

        when:
        def output = captureStdout {
            run(command)
        }

        then: 'the earlier copy is shown, and the clone is as it was'
        output.contains(shown)
        gitOutput(clone, 'rev-parse', 'refs/remotes/origin/gnomish/PROJ-1') == earlier
        snapshot() == before

        and: "one line names the task and the ref, and says that origin answered and what git reported"
        logs.list.size() == 1
        def line = logs.list[0].formattedMessage
        line.startsWith(OperatorEvent.TRACKING_PAIR_NOT_REFRESHED.head())
        line.contains('taskId=PROJ-1')
        line.contains('refs/remotes/origin/gnomish/PROJ-1')
        line.contains('origin carries gnomish/PROJ-1')
        line.contains('fatal: bad object refs/heads/unrelated')

        cleanup:
        logs?.detach()

        where:
        command | shown
        'status' | 'Task: PROJ-1'
        'usage' | 'implement'
    }

    private void run(String command) {
        def args = new DefaultApplicationArguments(command, '--dir=' + clone, 'PROJ-1')
        def scope = RegisteredCloneFixture.scope(registeredClone)
        command == 'status'
                ? new StatusCommand(TaskGitFixture.realClaimless(), scope, liveConsole(), TrackerValidatorStub.plainSource()).run(args)
                : new UsageCommand(TaskGitFixture.realClaimless(), scope, liveConsole(), new VirtualClock()).run(args)
    }
}
