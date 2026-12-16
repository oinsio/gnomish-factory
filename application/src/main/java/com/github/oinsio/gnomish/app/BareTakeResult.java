package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.app.take.TakeResult;
import com.github.oinsio.gnomish.app.take.TaskSummaryAssembler;
import com.github.oinsio.gnomish.status.TaskSummary;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The result of one bare {@code take} beside the task it claimed: a bare take learns which task it
 * works only at its claim ({@link BareTakeClaimWalk#resolve}), so the claimed {@link TaskRef}
 * travels back with the {@link TakeResult} as a value, never through the logging context (design D3
 * of fix-untruthful-operator-reports, as amended 2026-12-15). A run that claimed nothing — an empty
 * or held queue, a WIP-blocked queue, every candidate lost to a race — carries no ref.
 *
 * <p>Implements FR5, D3 of fix-untruthful-operator-reports.
 *
 * @param result the run's own result, as the walk returned it; never null
 * @param claimed the task this run claimed and worked, or empty when it claimed none; never null
 */
record BareTakeResult(TakeResult result, Optional<TaskRef> claimed) {

    BareTakeResult {
        Objects.requireNonNull(result, "result");
        Objects.requireNonNull(claimed, "claimed");
    }

    /** A run that claimed {@code ref} and worked it to {@code result}. */
    static BareTakeResult claimed(TaskRef ref, TakeResult result) {
        return new BareTakeResult(result, Optional.of(ref));
    }

    /** A run that claimed no task: its result describes a run that never happened. */
    static BareTakeResult unclaimed(TakeResult result) {
        return new BareTakeResult(result, Optional.empty());
    }

    /**
     * The canonical summary of this run, assembled under the claimed task's id, or null when the run
     * claimed nothing — a pickup that never started has no summary.
     */
    @Nullable
    TaskSummary summary(TaskSummaryAssembler summaries, Duration wall) {
        return claimed.map(ref -> summaries.assemble(ref.id(), result, wall)).orElse(null);
    }
}
