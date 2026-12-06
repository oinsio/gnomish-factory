package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.OperatorAdmission
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import java.nio.file.Files
import java.nio.file.Path

/**
 * The real-git setting of the operator's admission specs (FR22 of harden-verification-integrity,
 * design D27): the admission run over a clone reconciled as a claimless resume reconciles it, and the
 * operator's pushes a range can hold — a plain commit, a merge, a service subject, an envelope edit.
 */
trait OperatorAdmissionFixture implements ForeignRangeOriginFixture {

    OperatorAdmission admit(Path clone, GitRunner git = runner) {
        new GitOperatorAdmission(git, new VirtualClock()).admit(clone, TASK)
    }

    /** A container clone at the parked pair, reconciled as a claimless resume reconciles it. */
    Path reconciledContainerClone(String parked) {
        def clone = containerClone(parked, parked)
        new GitTaskBranches(runner, ClaimEpochSource.NONE, VirtualTimeGitRetries.gitInfrastructure())
                .ensureLocalTaskBranch(clone, TASK)
        clone
    }

    /** The host clone A, its task worktree reconciled with origin as a host resume reconciles it. */
    Path reconciledHostClone() {
        new GitTaskWorktrees(runner, ClaimEpochSource.NONE).reconcile(worktreeFor(TASK), TASK, BRANCH)
        cloneDir
    }

    /** A merge commit pushed onto the task branch at origin, as a pull request's "update branch" makes. */
    String mergePush() {
        operator = seedClone(tempDir, origin.toString(), tempDir.resolve('operator'))
        gitOutput(operator, 'checkout', '-q', '-b', 'side', 'origin/main')
        commit(operator, 'side.txt', 'side work')
        gitOutput(operator, 'checkout', '-q', '-b', 'task', "origin/${BRANCH}")
        gitOutput(operator, 'merge', '-q', '--no-ff', '-m', 'Merge main into task', 'side')
        gitOutput(operator, 'push', '-q', 'origin', "HEAD:${HEAD}")
        gitOutput(operator, 'rev-parse', 'HEAD')
    }

    /** One operator commit of {@code path} with {@code subject}, pushed onto the branch at origin. */
    String operatorCommitPush(String path, String content, String subject) {
        operator = seedClone(tempDir, origin.toString(), tempDir.resolve('operator'))
        gitOutput(operator, 'checkout', '-q', '-b', 'task', "origin/${BRANCH}")
        Files.createDirectories(operator.resolve(path).parent)
        Files.writeString(operator.resolve(path), content)
        gitOutput(operator, 'add', '-A')
        gitOutput(operator, 'commit', '-q', '-m', subject)
        gitOutput(operator, 'push', '-q', 'origin', "HEAD:${HEAD}")
        gitOutput(operator, 'rev-parse', 'HEAD')
    }
}
