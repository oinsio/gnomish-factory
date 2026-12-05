package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.gittransfer.GitTransfer
import java.nio.file.Path

/** The production runner whose pushes never land — a process killed after its ref transaction. */
final class PushRefused implements GitRunner {
    @Delegate
    private final GitRunner real

    PushRefused(GitRunner real) {
        this.real = real
    }

    @Override
    GitCommandResult run(Path cwd, GitTransfer transfer) {
        transfer.argv().contains('push') ? GitCommandResult.of(1, '', 'killed before the push') : real.run(cwd, transfer)
    }
}

/** The production runner that runs {@code action} as each of the first {@code times} range inspections starts. */
final class OnRangeInspection implements GitRunner {
    @Delegate
    private final GitRunner real
    private final Closure action
    private int left

    OnRangeInspection(GitRunner real, int times, Closure action) {
        this.real = real
        this.left = times
        this.action = action
    }

    @Override
    GitCommandResult run(Path cwd, String... args) {
        if (left> 0 && commitWalk(args)) {
            left--
            action.call()
        }
        real.run(cwd, args)
    }

    /** The inspection's walk of the range's commits: one per inspection (the path walk is the other). */
    private static boolean commitWalk(String... args) {
        def argv = args as List
        argv.take(2) == ['log', '--no-color'] && !argv.contains('--name-only')
    }
}
