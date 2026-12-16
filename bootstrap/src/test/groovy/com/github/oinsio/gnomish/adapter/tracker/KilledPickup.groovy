package com.github.oinsio.gnomish.adapter.tracker

import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.GitTaskRepository
import com.github.oinsio.gnomish.adapter.git.HostRoundPersistence
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.app.TaskGitFixture
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.ModelUsage
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TokenUsage
import com.github.oinsio.gnomish.domain.engine.ToolCall
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Duration
import java.time.Instant

/**
 * A pickup killed after recording one round, modelled at the ports as {@code
 * TakeLifecycleCrashReapReclaimSpecBase} models one: a factory process cannot be killed from inside
 * its own JVM. The real tracker issues the tenure's epoch through {@link Tracker#claim}, the real
 * git adapters write the branch from the bundle's own book holding that epoch, one round is
 * recorded in the state's history, and the reaper's own port operation returns the dead claim. A
 * killed process writes no summary line, so its round belongs to no pickup's line (NG8).
 */
trait KilledPickup implements BareGitRepoFixture {

    /** The tokens of the killed pickup's one round, unlike a fake-agent round's so a sum shows them. */
    static final TokenUsage KILLED_ROUND = new TokenUsage(1000, 100, 0, 0)

    abstract RegisteredClone getRegisteredClone()

    abstract Path getProjectDir()

    abstract Tracker getTracker()

    /** Claims {@code ref}, records one round of {@code model} at {@code stage}, and reaps the claim. */
    void killedAfterOneRound(TaskRef ref, String stage, String model) {
        def epoch = (tracker.claim(ref, 'instance-killed') as ClaimResult.Acquired).epoch()
        def git = TaskGitFixture.real()
        git.epochs().issued(ref.id(), epoch)
        def runner = new GitProcessRunner()
        def base = currentBranch(projectDir)
        new GitTaskRepository(runner, registeredClone, git.epochs(), new VirtualClock()).createTask(
                new TaskContext(ref.id(), UntrustedText.tracker('Add widgets'), UntrustedText.tracker('please add widgets'), List.<Decision> of()),
                TaskStart.commit(projectDir, base),
                TaskStart.pin(base, BaseRule.REPOSITORY_DEFAULT_BRANCH),
                TaskState.atStageStart(stage))
        def startedAt = Instant.parse('2026-07-18T09:00:00Z')
        def usage = new ExecutorUsage(null, [], [(model): new ModelUsage(KILLED_ROUND, null)])
        def round = AttemptRecords.identified(ref.id(), stage, AttemptRecords.TOKEN, 0, AttemptRecord.Result.CANNOT_VERIFY,
                startedAt, [], usage, [], Stop.none())
        HostRoundPersistence.over(runner, registeredClone.worktrees().resolve(ref.id()), ref.id(), git.epochs()).persist(
                ref.id(),
                TaskState.atStageStart(stage).recordUnburnedRound(round, ExecutorVersions.none()),
                new ToolTrace(new AttemptKey(ref.id(), stage, 0), [
                    new ToolCall(0, 'bash', startedAt, Duration.ofMillis(50))
                ]))
        def observed = tracker.listOpen().find { it.ref() == ref }
        tracker.removeStaleClaim(ref, observed.facts().claim())
    }
}
