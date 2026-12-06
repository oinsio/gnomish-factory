package com.github.oinsio.gnomish.app.port.git;

/**
 * The clone a branch medium's attempt commits live in, as the maker of the run's {@link
 * AttemptChangesSource} (design D2 as amended 2026-12-04 of harden-verification-integrity): the host
 * run's clone, whose worktree the snapshot is committed in, and the container run's factory clone,
 * which the harvest lands the snapshot in. A medium hands its clone; the run's assembly builds the one
 * source over the run's round cell ({@code ExecutorAdapterSelector.stageRounds}), so the fresh run and
 * the resume reach the attempt by the same read of the same cell. A role interface the composition
 * root implements over git, so a spec fakes the seam with a type it owns (process-invariants.md,
 * "Three clauses", clause 3).
 *
 * <p>Implements FR3, FR4 of harden-verification-integrity.
 */
public interface AttemptClone {

    /**
     * The run's attempt changes, over {@code rounds}.
     *
     * @param rounds the run's round cell; its closed round names the attempt commit; never null
     * @return the source; never null
     */
    AttemptChangesSource changes(CurrentRound rounds);
}
