package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.gittransfer.GitTransfer
import java.nio.file.Path

/**
 * The production runner that runs {@code action} once, right before the first push starts. It puts
 * another writer's step after everything the push read and before git sends anything, on one thread,
 * so the spec makes the order and does not wait for it. The action uses a runner of its own.
 */
final class ActsBeforePush implements GitRunner {

    private final GitRunner real
    private final Closure<?> action
    private boolean acted

    ActsBeforePush(GitRunner real, Closure<?> action) {
        this.real = real
        this.action = action
    }

    /** Whether the action has run: a spec asserts it, so a push that never started cannot pass. */
    boolean hasActed() {
        acted
    }

    @Override
    GitCommandResult run(Path cwd, String... args) {
        real.run(cwd, args)
    }

    @Override
    GitCommandResult run(Path cwd, GitTransfer transfer) {
        if (!acted && ScriptedGit.withoutConfigPairs(transfer.argv()).first() == 'push') {
            action.call()
            acted = true
        }
        real.run(cwd, transfer)
    }

    @Override
    GitCommandResult run(Path cwd, RefTransaction transaction) {
        real.run(cwd, transaction)
    }
}
