package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import java.nio.file.Files
import java.nio.file.Path

/**
 * The real-git history of a foreign range at origin (design D28 rule 3 of
 * harden-verification-integrity), for the specs of the replica reconciler's retreat: instance A
 * parks the task (or leaves its round open) and pushes the pair; an operator pushes a commit onto
 * the branch at origin; a container clone B adopted it above the register; the operator then forces
 * origin's branch back. The implementing spec supplies the {@code @TempDir}.
 */
trait ForeignRangeOriginFixture implements BareGitRepoFixture, TaskSeedFixture {

    static final String TASK = 'PROJ-1'
    static final String BRANCH = 'gnomish/PROJ-1'
    static final String HEAD = 'refs/heads/gnomish/PROJ-1'
    static final String REGISTER = 'refs/gnomish-factory/PROJ-1'

    static final ClaimEpochSource TENURE = { String taskId ->
        Optional.of(new ClaimEpoch(7L))
    } as ClaimEpochSource

    GitProcessRunner runner = new GitProcessRunner()
    Path cloneDir
    RegisteredClone registeredClone
    Path origin
    Path operator

    abstract Path getTempDir()

    /** Instance A's clone holds the task, parked (or still in a round), its pair pushed to origin. */
    String pushedTask(boolean parked) {
        origin = initBareRepo(tempDir, 'origin.git')
        cloneDir = initWorkingRepo(tempDir, 'a')
        Files.writeString(cloneDir.resolve('init.txt'), 'init')
        commitAll(cloneDir, 'init')
        FixtureGitConfig.addRemote(cloneDir, 'origin', origin.toString())
        gitOutput(cloneDir, 'push', 'origin', 'HEAD:refs/heads/main')
        registeredClone = RegisteredCloneFixture.registered(tempDir.resolve('home'), cloneDir)
        seedTask(TASK)
        if (parked) {
            new GitTaskRepository(runner, registeredClone, ClaimEpochSource.NONE, new VirtualClock())
                    .apply(TASK, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Paused(StartStates.at('implement'), FinalContextFixture.ANY, 'implement')), TrackerWrite.OWED))
            registerTip(cloneDir, TASK)
        }
        gitOutput(cloneDir, 'push', 'origin', HEAD, REGISTER)
        gitOutput(cloneDir, 'rev-parse', REGISTER)
    }

    /** The operator's commit pushed onto the branch at origin, from a clone of their own. */
    String operatorPush() {
        operator = seedClone(tempDir, origin.toString(), tempDir.resolve('operator'))
        gitOutput(operator, 'checkout', '-q', '-b', 'task', "origin/${BRANCH}")
        commit(operator, 'operator.txt', 'an edit the factory never wrote')
        gitOutput(operator, 'push', '-q', 'origin', "HEAD:${HEAD}")
        gitOutput(operator, 'rev-parse', 'HEAD')
    }

    /** Container clone B, its branch at {@code tip} above the register {@code register}. */
    Path containerClone(String tip, String register) {
        def clone = seedClone(tempDir, origin.toString(), tempDir.resolve('b'))
        gitOutput(clone, 'update-ref', HEAD, tip)
        gitOutput(clone, 'update-ref', REGISTER, register)
        clone
    }

    /** The operator removes the range at origin: the branch is forced back to {@code tip}. */
    void originForcedTo(String tip) {
        gitOutput(operator, 'push', '-q', '--force', 'origin', "${tip}:${HEAD}")
    }

    BranchShape shape(Path clone) {
        new GitTaskBranches(runner, ClaimEpochSource.NONE, VirtualTimeGitRetries.gitInfrastructure()).classifyShape(clone, TASK)
    }

    /** The reconciler's discard lines among the captured {@code logs}. */
    static List<String> discards(def logs) {
        logs.list.findAll {
            it.formattedMessage.startsWith(OperatorEvent.REPLICA_LOCAL_BRANCH_DISCARDED.head())
        }*.formattedMessage
    }
}
