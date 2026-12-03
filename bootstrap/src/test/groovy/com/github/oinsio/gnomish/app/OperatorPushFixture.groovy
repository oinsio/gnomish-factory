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
}
