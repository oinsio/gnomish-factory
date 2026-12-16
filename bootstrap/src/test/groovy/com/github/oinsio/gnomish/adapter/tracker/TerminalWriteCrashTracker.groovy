package com.github.oinsio.gnomish.adapter.tracker

import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker

/**
 * A tracker whose terminal writes fail: a park or a finish throws, as a tracker that went away at
 * the end of a pickup would, so the failure reaches the claimed run uncaught and the abort protocol
 * ends it ({@code TakeCrashAbort}). Every other call reaches the delegate. A delegating wrapper
 * rather than a Spock spy because the tracker adapters under it are {@code final}.
 */
final class TerminalWriteCrashTracker implements Tracker {

    @Delegate(excludes = ['park', 'finish'])
    private final Tracker delegate

    TerminalWriteCrashTracker(Tracker delegate) {
        this.delegate = delegate
    }

    @Override
    void park(TaskRef ref, ParkReason reason, String report) {
        throw new IllegalStateException('the tracker went away on the terminal park write')
    }

    @Override
    void finish(TaskRef ref, String summary) {
        throw new IllegalStateException('the tracker went away on the terminal finish write')
    }
}
