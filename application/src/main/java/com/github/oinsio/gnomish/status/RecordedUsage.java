package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.domain.engine.AttemptRecord;
import com.github.oinsio.gnomish.domain.engine.UsageFold;
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot;
import java.util.List;

/**
 * A task's recorded rounds checked against the totals the task records (FR18 of
 * define-executor-contract; design D8 as amended 2026-12-16 and D11, row {@code RecordedUsage}, of
 * fix-untruthful-operator-reports): the one owner of that check. {@link #of} folds the rounds once
 * through {@link UsageFold} and answers {@link Agreed} — the rounds with the totals they fold to —
 * or {@link Disagreeing} — the fold and the recorded totals, apart.
 *
 * <p>An {@link Agreed} is made by {@link #of} alone: its constructor is private, and it is a class,
 * not a record, since a record's canonical constructor is as visible as the record (the {@code
 * RecordedRounds} precedent). The renderer of {@code gnomish usage --markdown} takes it in place of
 * a round list and a snapshot, so the sentence it prints — the rounds "folded once and checked
 * against its recorded totals" — cannot be reached without the check.
 *
 * <p>Implements FR10 of fix-untruthful-operator-reports; FR18 of define-executor-contract.
 */
public sealed interface RecordedUsage permits RecordedUsage.Agreed, RecordedUsage.Disagreeing {

    /**
     * Checks {@code rounds} against {@code recordedTotals}.
     *
     * @param rounds every recorded round of the task, oldest to newest; possibly empty
     * @param recordedTotals the totals the task records, read apart from the rounds; never null
     * @return {@link Agreed} when the rounds fold to {@code recordedTotals}, otherwise {@link
     *     Disagreeing}; never null
     */
    static RecordedUsage of(List<AttemptRecord> rounds, UsageSnapshot recordedTotals) {
        UsageSnapshot folded = UsageFold.foldAll(rounds);
        if (folded.equals(recordedTotals)) {
            return new Agreed(rounds, recordedTotals);
        }
        return new Disagreeing(folded, recordedTotals);
    }

    /** Rounds whose fold equals the totals the task records; only {@link RecordedUsage#of} makes one. */
    final class Agreed implements RecordedUsage {

        private final List<AttemptRecord> rounds;
        private final UsageSnapshot totals;

        private Agreed(List<AttemptRecord> rounds, UsageSnapshot totals) {
            this.rounds = List.copyOf(rounds);
            this.totals = totals;
        }

        /** Returns the recorded rounds, oldest to newest; possibly empty. */
        public List<AttemptRecord> rounds() {
            return rounds;
        }

        /** Returns the totals the task records, which the rounds fold to; never null. */
        public UsageSnapshot totals() {
            return totals;
        }
    }

    /**
     * Rounds whose fold differs from the totals the task records: a record that disagrees with
     * itself, whose figures no report states as the task's.
     *
     * @param folded the fold of the recorded rounds; never null
     * @param recorded the totals the task records; never null
     */
    record Disagreeing(UsageSnapshot folded, UsageSnapshot recorded) implements RecordedUsage {}
}
