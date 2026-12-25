package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.gittransfer.GitTransfer
import java.nio.file.Path

/**
 * The production runner that runs {@code action} once, right after the first git call whose argv
 * {@code matches} has returned and before its caller sees the answer. It puts another writer's step
 * at a chosen point of the code under test on one thread, so the spec makes the order and does not
 * wait for it.
 *
 * <p>All three entries of the role are watched. A transfer is matched by its own argv and a ref
 * transaction by {@link RefTransaction#ARGV}. The action uses a runner of its own.
 */
final class ActsAfterGitCall implements GitRunner {

    private final GitRunner real
    private final Closure<Boolean> matches
    private final Closure<?> action
    private boolean acted

    ActsAfterGitCall(GitRunner real, Closure<Boolean> matches, Closure<?> action) {
        this.real = real
        this.matches = matches
        this.action = action
    }

    /** The runner that acts after the very first git call, whatever that call is. */
    static ActsAfterGitCall first(GitRunner real, Closure<?> action) {
        new ActsAfterGitCall(real, { List<String> argv -> true }, action)
    }

    /** Whether the action has run: a spec asserts it, so a call that never matched cannot pass. */
    boolean hasActed() {
        acted
    }

    @Override
    GitCommandResult run(Path cwd, String... args) {
        answered(args as List<String>, real.run(cwd, args))
    }

    @Override
    GitCommandResult run(Path cwd, GitTransfer transfer) {
        answered(transfer.argv(), real.run(cwd, transfer))
    }

    @Override
    GitCommandResult run(Path cwd, RefTransaction transaction) {
        answered(RefTransaction.ARGV, real.run(cwd, transaction))
    }

    private GitCommandResult answered(List<String> argv, GitCommandResult result) {
        if (!acted && matches.call(argv)) {
            action.call()
            acted = true
        }
        result
    }
}
