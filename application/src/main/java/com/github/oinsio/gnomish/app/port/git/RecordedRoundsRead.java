package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The tracker reports' read of a task's recorded rounds (FR24, design D5 as amended 2026-12-05, D8
 * row "Recorded rounds of a task" of harden-verification-integrity): the usage walk's own history,
 * through {@link TaskStoreGit#usageHistory} — its second consumer beside {@code gnomish usage}, and
 * still the one reader of that history — handed on as {@link RecordedRounds}, the one type a report
 * builder takes its rounds in.
 *
 * <p>The read runs in the factory clone, where the register lives: the take's touchpoint fetch has
 * already brought origin's pair in, and the last round's commit carries its record, so a fresh exit
 * and a recovering pickup read the same rows through the same parse ({@code crash-consistency.md},
 * items 11 and 14).
 *
 * <p>A history that cannot be read — no branch, no register, a git read that failed — never fails
 * the report: the report names the rounds unavailable and why, this class logs one WARN, and the
 * tracker write goes on. A finish that failed on its own report would stall the task for good, and
 * an empty list would read as "no rounds".
 *
 * <p>Implements FR24 of harden-verification-integrity.
 */
public final class RecordedRoundsRead {

    private static final Logger log = LoggerFactory.getLogger(RecordedRoundsRead.class);

    private final TaskStoreGit store;

    /** @param store the task store whose usage history the rounds are read from; never null */
    public RecordedRoundsRead(TaskStoreGit store) {
        this.store = store;
    }

    /**
     * Reads the rounds {@code taskId}'s branch records up to its registered commit.
     *
     * @param cloneDir the factory clone the task branch and its register live in; never null
     * @param taskId the tracker's original taskId; never null
     * @return the recorded rounds, or the reason they are unavailable; never null
     */
    public RecordedRounds read(Path cloneDir, String taskId) {
        try {
            return logged(taskId, classified(store.usageHistory(cloneDir, taskId)), null);
        } catch (RuntimeException failure) {
            var reason = UntrustedText.factory("the task branch's history could not be read ("
                    + failure.getClass().getSimpleName() + ")");
            return logged(taskId, RecordedRounds.unavailable(reason), failure);
        }
    }

    private static RecordedRounds classified(UsageHistoryResult history) {
        return switch (history) {
            case UsageHistoryResult.Found found ->
                RecordedRounds.found(
                        found.rows().stream().map(UsageRow::attempt).toList());
            case UsageHistoryResult.Unregistered ignored ->
                RecordedRounds.unavailable(
                        UntrustedText.factory("no factory register names a commit of the task branch"));
            case UsageHistoryResult.NotFound ignored ->
                RecordedRounds.unavailable(UntrustedText.factory("no task branch was found in the clone"));
        };
    }

    private static RecordedRounds logged(String taskId, RecordedRounds rounds, @Nullable RuntimeException failure) {
        rounds.unavailableReason()
                .ifPresent(reason -> log.warn(
                        OperatorEvent.TRACKER_REPORT_ROUNDS_UNAVAILABLE.head()
                                + "report: the rounds of task {} are unavailable, so the report lists none: {}",
                        taskId,
                        reason.forLog(),
                        failure));
        return rounds;
    }
}
