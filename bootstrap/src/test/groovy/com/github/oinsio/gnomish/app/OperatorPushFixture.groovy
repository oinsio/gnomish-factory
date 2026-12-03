package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import java.nio.file.Files
import java.nio.file.Path

/**
 * An operator's commit pushed onto a task branch at origin from a clone of their own — the write
 * no factory writer makes, which leaves a foreign range above a parked register (FR23 of
 * harden-verification-integrity, design D28). Shared by the {@code take} and {@code run} specs of
 * that shape.
 */
trait OperatorPushFixture implements BareGitRepoFixture {

    /**
     * @param parent the directory the operator's clone is made under
     * @param origin the bare origin
     * @param branch the task branch, e.g. {@code gnomish/PROJ-1}
     * @return the pushed commit, origin's new tip
     */
    String pushedByOperator(Path parent, Path origin, String branch) {
        Path work = parent.resolve('operator')
        seedClone(parent, origin.toString(), work)
        gitOutput(work, 'checkout', '-q', '-b', 'task', 'origin/' + branch)
        Files.writeString(work.resolve('operator.txt'), 'an edit the factory never wrote')
        gitOutput(work, 'add', '-A')
        gitOutput(work, '-c', 'user.email=o@b.c', '-c', 'user.name=o', 'commit', '-q', '-m', 'operator edit')
        gitOutput(work, 'push', '-q', 'origin', "HEAD:refs/heads/${branch}")
        gitOutput(work, 'rev-parse', 'HEAD')
    }

    /**
     * A merge commit pushed onto the task branch at origin, as a pull request's "update branch"
     * makes one: a side commit on origin's {@code base}, merged into the branch.
     *
     * @param parent the directory the reviewer's clone is made under
     * @param origin the bare origin
     * @param branch the task branch, e.g. {@code gnomish/PROJ-1}
     * @param base the branch the side commit is made on
     * @return the merge commit, origin's new tip
     */
    String mergedByReviewer(Path parent, Path origin, String branch, String base) {
        Path work = parent.resolve('reviewer')
        seedClone(parent, origin.toString(), work)
        gitOutput(work, 'checkout', '-q', '-b', 'side', 'origin/' + base)
        Files.writeString(work.resolve('side.txt'), 'side work')
        gitOutput(work, 'add', '-A')
        gitOutput(work, '-c', 'user.email=r@b.c', '-c', 'user.name=r', 'commit', '-q', '-m', 'side work')
        gitOutput(work, 'checkout', '-q', '-b', 'task', 'origin/' + branch)
        gitOutput(work, '-c', 'user.email=r@b.c', '-c', 'user.name=r', 'merge', '-q', '--no-ff', '-m', 'Merge base into task', 'side')
        gitOutput(work, 'push', '-q', 'origin', "HEAD:refs/heads/${branch}")
        gitOutput(work, 'rev-parse', 'HEAD')
    }
}
