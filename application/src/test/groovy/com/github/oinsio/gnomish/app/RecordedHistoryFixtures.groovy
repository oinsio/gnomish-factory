package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.git.RecordedRoundsRead
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.git.UsageHistoryResult
import com.github.oinsio.gnomish.app.port.git.UsageRow
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import java.nio.file.Path

/**
 * The recorded-rounds read a take exit lists its report's rounds from (FR24 of
 * harden-verification-integrity), over a task store whose usage history this fixture answers: no
 * round, the rounds an engine run really persisted, or a store whose history read answers {@code
 * history}. The specs of the walk itself, over a real branch, are {@code UsageHistoryWalker*Spec};
 * the end-to-end read is {@code TrackerReportRecordIdentitySpec}.
 *
 * <p>Test fixture; not production code, never PIT-mutated.
 */
final class RecordedHistoryFixtures {

    private RecordedHistoryFixtures() {}

    /** A read over a branch that records no round. */
    static RecordedRoundsRead none() {
        answering(new UsageHistoryResult.Found([], UsageSnapshot.EMPTY))
    }

    /**
     * A read over the rounds an engine run handed {@code persistence}, oldest first, each counted
     * once by the identity its record carries — as the walk counts the records of the round commits
     * a branch carries, every commit listing the stage's rounds so far.
     */
    static RecordedRoundsRead recordedBy(InMemoryAttemptPersistence persistence) {
        List<AttemptRecord> rounds = []
        persistence.entries*.state*.attempts().flatten().each { AttemptRecord round ->
            if (!rounds.any { identity(it) == identity(round) }) {
                rounds << round
            }
        }
        answering(new UsageHistoryResult.Found(rounds.collect {
            new UsageRow(it)
        }, UsageSnapshot.EMPTY))
    }

    /** A read over a store whose usage history answers {@code history}. */
    static RecordedRoundsRead answering(UsageHistoryResult history) {
        new RecordedRoundsRead([usageHistory: { Path clone, String taskId ->
                history
            }] as TaskStoreGit)
    }

    /** A read over a store whose usage history throws {@code failure}. */
    static RecordedRoundsRead failing(RuntimeException failure) {
        new RecordedRoundsRead([usageHistory: { Path clone, String taskId ->
                throw failure
            }] as TaskStoreGit)
    }

    private static List<Object> identity(AttemptRecord round) {
        [
            round.taskId(),
            round.stage(),
            round.roundToken(),
            round.round()
        ]
    }
}
