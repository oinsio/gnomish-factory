package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.gittransfer.GitTransfer
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The production runner, holding its caller once the pair read is complete (the race spec of the
 * denials commit, {@code InterruptedDenialsRaceSpec}): one {@code show-ref} reads the branch and the
 * register, and with the tip at the register nothing reads the pair again before the ref
 * transaction, so the writer is held between its reading and its only lock.
 */
final class HeldAfterPairRead implements GitRunner {
    private final GitRunner real
    private final String register
    private final CountDownLatch read = new CountDownLatch(1)
    private final CountDownLatch go = new CountDownLatch(1)

    HeldAfterPairRead(GitRunner real, String register) {
        this.real = real
        this.register = register
    }

    void awaitRead() {
        assert read.await(30, TimeUnit.SECONDS): 'the held writer never read the pair'
    }

    void release() {
        go.countDown()
    }

    @Override
    GitCommandResult run(Path cwd, String... args) {
        def result = real.run(cwd, args)
        if (read.count> 0 && args.length> 0 && args[0] == 'show-ref' && args[-1] == register) {
            read.countDown()
            assert go.await(30, TimeUnit.SECONDS)
        }
        result
    }

    @Override
    GitCommandResult run(Path cwd, GitTransfer transfer) {
        real.run(cwd, transfer)
    }

    @Override
    GitCommandResult run(Path cwd, RefTransaction transaction) {
        real.run(cwd, transaction)
    }
}
