package com.github.oinsio.gnomish.adapter.tracker

import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.ReadyTask
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker

/**
 * A tracker whose human answers a park before the feed's next poll: after a {@code park} reaches
 * the delegate, the next {@code listReady} first runs {@code human} once (the reply and the return
 * to Ready), so one {@code serve --drain} run takes the same task twice. The return waits for the
 * poll rather than running inside the park, so the slot that parked has finished and released its
 * claim before the task is Ready again. A delegating wrapper rather than a Spock spy because the
 * tracker adapters under it are {@code final}.
 */
final class HumanBetweenPollsTracker implements Tracker {

    @Delegate(excludes = ['park', 'listReady'])
    private final Tracker delegate
    private final Runnable human
    private volatile boolean parked

    HumanBetweenPollsTracker(Tracker delegate, Runnable human) {
        this.delegate = delegate
        this.human = human
    }

    @Override
    void park(TaskRef ref, ParkReason reason, String report) {
        delegate.park(ref, reason, report)
        parked = true
    }

    @Override
    List<ReadyTask> listReady(int limit) {
        if (parked) {
            parked = false
            human.run()
        }
        delegate.listReady(limit)
    }
}
