package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.SeededCloneFixture
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

/**
 * Builds a task branch of a named shape on the seeded clone — every shape of the closed set the
 * classifier knows, legal or quarantined — the way the factory, or damage to its envelope, leaves
 * one (FR16, UX4 of harden-task-branch-contract). Real git through the host medium's own adapters.
 */
trait BranchShapeFixture implements SeededCloneFixture {

    /** The host medium's writer, claimless as a read-only command's seeding is. */
    TaskLifecycleStore repository() {
        TaskGitFixture.realClaimless().store().taskRepository(registeredClone)
    }

    void create(String taskId, TaskState state, List<Decision> decisions = []) {
        repository().createTask(new TaskContext(taskId, UntrustedText.tracker('Fix it'), UntrustedText.tracker('Body'), decisions),
                TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), state)
    }

    void withRound(String taskId) {
        persistRound(taskId, StartStates.at('implement').recordUnburnedRound(round(0, AttemptRecord.Result.PASSED, 500, 100), ExecutorVersions.none()))
    }

    /** A task with one round, then {@code damage} committed to its envelope as a broken factory writer would. */
    void damaged(String taskId, Closure damage) {
        withRound(taskId)
        def worktree = worktreeFor(taskId)
        damage(worktree.resolve('.gnomish-task'))
        runner.run(worktree, 'add', '-A')
        runner.run(worktree, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit', '-m', 'damage')
        // The damage is the factory's own record (a newer factory's version, a broken write), so it
        // is registered as its closing push would register it (design D13 of tighten-spec-contract):
        // damage above the register is the gnome's, and changes no shape.
        registerTip(cloneDir, taskId)
    }

    void finished(String taskId, TaskOutcome outcome, boolean cleanedUp = false) {
        withRound(taskId)
        repository().apply(taskId, new RunCommand.End(RecordedOutcome.of(outcome), TrackerWrite.OWED))
        if (cleanedUp) {
            repository().finishCleanup(taskId)
        }
    }

    /**
     * A task with one round whose register this clone does not hold — as a plain {@code git fetch}
     * leaves a task branch (design D13 of fix-terminal-receipt-convergence). With {@code tracking},
     * the branch is held only as a remote-tracking ref, its local head and worktree gone.
     */
    void unregistered(String taskId, boolean tracking = false) {
        withRound(taskId)
        String head = 'refs/heads/gnomish/' + taskId
        if (tracking) {
            assert runner.run(cloneDir, 'update-ref', 'refs/remotes/origin/gnomish/' + taskId, head).exitCode() == 0
            assert runner.run(cloneDir, 'worktree', 'remove', '--force', worktreeFor(taskId).toString()).exitCode() == 0
            assert runner.run(cloneDir, 'update-ref', '-d', head).exitCode() == 0
        }
        assert runner.run(cloneDir, 'update-ref', '-d', 'refs/gnomish-factory/' + taskId).exitCode() == 0
    }

    /**
     * A parked task with one commit above its register that no factory writer made — the shape an
     * operator's push onto a waiting task leaves (FR23 of harden-verification-integrity, D28).
     *
     * @return the foreign commit, the branch tip
     */
    String foreignRange(String taskId) {
        branchOfShape('Parked', taskId)
        def worktree = worktreeFor(taskId)
        Files.writeString(worktree.resolve('operator.txt'), 'an edit the factory never wrote')
        assert runner.run(worktree, 'add', '-A').exitCode() == 0
        assert runner.run(worktree, '-c', 'user.email=o@b.c', '-c', 'user.name=o', 'commit', '-m', 'operator edit').exitCode() == 0
        gitOutput(worktree, 'rev-parse', 'HEAD')
    }

    static String versionOne(Path file) {
        Files.readString(file).replaceFirst(/"version"\s*:\s*2/, '"version":1')
    }

    /** Builds a branch of the named shape the way the factory, or damage to it, leaves one. */
    void branchOfShape(String shape, String taskId) {
        def implement = StartStates.at('implement')
        switch (shape) {
                    case 'Bare' -> runner.run(cloneDir, 'branch', 'gnomish/' + taskId)
                    case 'Created' -> create(taskId, implement)
                    // A visit a decision opened, with no round since (design D4 of model-task-run-aggregate).
                    case 'Answered' -> create(taskId, implement.decided(), [
                        new Decision('go on', 'implement', 'op', Instant.EPOCH, DecisionScope.TASK)
                    ])
                    case 'AwaitingApproval' -> create(taskId, new TaskState(new Position.AwaitingApproval('implement'), StageVisit.first(), 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0))
                    case 'InProgress' -> withRound(taskId)
                    case 'Parked' -> finished(taskId, new TaskOutcome.Paused(StartStates.at('verify'), FinalContextFixture.ANY, 'implement'))
                    case 'CompletedUncleaned' -> finished(taskId, new TaskOutcome.Completed(implement, FinalContextFixture.ANY))
                    case 'Delivered' -> finished(taskId, new TaskOutcome.Completed(implement, FinalContextFixture.ANY), true)
                    case 'Corrupt' -> damaged(taskId) { Path dir ->
                        Files.writeString(dir.resolve('state.json'), '{ not json')
                    }
                    case 'Unknown' -> damaged(taskId) { Path dir ->
                        Files.delete(dir.resolve('task.json'))
                    }
                    case 'Unregistered' -> unregistered(taskId)
                    case 'ForeignRange' -> foreignRange(taskId)
                    case 'UnsupportedVersion' -> damaged(taskId) { Path dir ->
                        Files.writeString(dir.resolve('state.json'), versionOne(dir.resolve('state.json')))
                    }
                    default -> throw new IllegalArgumentException(shape)
                }
    }
}
