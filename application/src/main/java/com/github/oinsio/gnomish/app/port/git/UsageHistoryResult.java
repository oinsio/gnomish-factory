package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.domain.engine.UsageSnapshot;
import java.util.List;

/**
 * The outcome of {@code UsageHistoryWalker#walk}: either the task branch was located and its
 * {@code state.json} history walked into rows, or no branch exists anywhere for the requested
 * task. Mirrors the {@link BranchStateResult} precedent so {@code usage} and {@code status} give
 * callers the same "not found is not a defect" shape (FR14).
 *
 * <p>Implements FR14 of add-git-workflow; FR18 of define-executor-contract; FR24 of
 * harden-verification-integrity.
 */
public sealed interface UsageHistoryResult {

    /**
     * The task branch was found and its {@code state.json} history walked successfully.
     *
     * @param rows every detected round, oldest to newest; possibly empty (a task with only a
     *     {@code task.json} commit and no rounds yet)
     * @param recordedTotals the {@code totals} the tip's {@code state.json} records — the round
     *     writers' figure, read apart from {@code rows}, which a reader re-folds and compares with
     *     it (design D15, FR18 of define-executor-contract)
     */
    record Found(List<UsageRow> rows, UsageSnapshot recordedTotals) implements UsageHistoryResult {}

    /**
     * The task branch was found, but no factory register names a commit of it, so no round is
     * recorded: a usage report shows none, and a tracker report says its rounds are unavailable
     * (FR24, design D5 as amended 2026-12-05 of harden-verification-integrity).
     */
    record Unregistered() implements UsageHistoryResult {}

    /**
     * No {@code gnomish/<task>} branch exists locally, as a remote-tracking ref, or on {@code
     * origin} — including after the narrow fetch attempt (see {@link BranchLocation.NotFound}).
     */
    record NotFound() implements UsageHistoryResult {}
}
