package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.domain.engine.AttemptRecord;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The rounds a task branch records, as a tracker report lists them (FR24, design D5 as amended
 * 2026-12-05, D8 row "Recorded rounds of a task" of harden-verification-integrity): every round of
 * every stage, oldest first, read from the first-parent history of {@code state.json} up to the
 * task's registered commit — or the reason that history could not be read.
 *
 * <p>Only {@link RecordedRoundsRead} makes one: the constructor and both factories are
 * package-private, so a report builder that takes this type takes the record's rounds and cannot be
 * handed the round list a run holds in memory, which the state file empties at every advance.
 *
 * <p>A class, not a record: a record's canonical constructor is as visible as the record, and its
 * accessors' redefinition trips PIT (hcoles/pitest#1285).
 *
 * <p>Implements FR24, UX2 of harden-verification-integrity.
 */
public final class RecordedRounds {

    private final List<AttemptRecord> rounds;
    private final @Nullable UntrustedText unavailable;

    private RecordedRounds(List<AttemptRecord> rounds, @Nullable UntrustedText unavailable) {
        this.rounds = List.copyOf(rounds);
        this.unavailable = unavailable;
    }

    /** The rounds the history records, oldest first. */
    static RecordedRounds found(List<AttemptRecord> rounds) {
        return new RecordedRounds(rounds, null);
    }

    /** A history that could not be read, and why. */
    static RecordedRounds unavailable(UntrustedText reason) {
        return new RecordedRounds(List.of(), reason);
    }

    /**
     * The recorded rounds, oldest first; each names its own stage ({@link AttemptRecord#stage()}).
     *
     * @return the rounds; empty when the history recorded none, or could not be read
     */
    public List<AttemptRecord> rounds() {
        return rounds;
    }

    /**
     * Why the history could not be read.
     *
     * @return the reason, or empty when the rounds were read
     */
    public Optional<UntrustedText> unavailableReason() {
        return Optional.ofNullable(unavailable);
    }
}
