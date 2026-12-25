package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.BaseRefKind;
import com.github.oinsio.gnomish.app.port.git.BaseRefreshOutcome;
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException;
import com.github.oinsio.gnomish.app.port.git.OriginContact;
import com.github.oinsio.gnomish.subprocess.Termination;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Turns one completed refresh fetch and its destination ref into an outcome, under the rule that
 * makes the refresh fail-closed: <em>both</em> the fetch and the ref must answer.
 *
 * <p>Neither half is sufficient on its own, and the asymmetry with {@link TaskBranchLocator} — where
 * an already-present ref is a perfectly good answer — is the point. The locator only needs <em>a</em>
 * branch; a refresh needs a <em>fresh</em> one. A clone that fetched {@code develop} last week still
 * resolves {@code refs/remotes/origin/develop}, so accepting the ref after a failed fetch would
 * report last week's commit as this claim's base — exactly the staleness this change exists to end
 * (FR6, M1). And a fetch that exits zero without leaving the destination behind delivered nothing,
 * so the ref must be read back too rather than trusting the status.
 *
 * <p>A fetch that <em>failed</em> is put to the same probe {@link CommitBaseFetch} uses: by the time
 * this method runs, an earlier refs read already told the caller origin holds the ref. A failed fetch
 * then means one of three things: origin stopped answering in between, origin answered and refused to
 * serve the ref, or the clone could not store what origin sent. Git's own words are the wrong evidence
 * to tell these apart (localized, reworded between releases), so {@link OriginProbe} asks a second,
 * simpler question instead: a remote that still answers may put a task-level refusal on the record, one
 * that does not may not. The probe does not separate the last two, so the refusal gives git's words and
 * names both ({@link UndeliveredBase}).
 *
 * <p>A fetch that exits <em>zero</em> and still leaves no ref takes the other road — {@code
 * Unavailable}, with no probe. Git reported success, so nothing here points at a refusal of this
 * ref, and the only honest statement is that freshness could not be established; the daemon is
 * charged for it and the task keeps its claim. The deliberate asymmetry with {@link CommitBaseFetch},
 * which probes on any non-delivery, is that a SHA fetch has no prior refs read to lean on at all
 * ({@code docs/adr/0006-base-refresh-fetch.md}, "Auth refusal vs. genuine outage").
 *
 * <p>A destination ref the clone could not read is no answer of this class. The refusal of {@link
 * RefLookup} is thrown on, because {@code Unavailable} means an outage of origin to its readers
 * (design D11 of fix-torn-pair-read).
 *
 * <p>A fetch git's own object validation refused is neither: it is asked about first, from the
 * stderr alone, and is a task-level refusal naming the object (FR5 of own-git-transfer-argv).
 *
 * <p>Implements FR6, FR9 of add-base-ref-resolution; FR5 of own-git-transfer-argv; FR12,
 * FR14, FR15 of fix-torn-pair-read.
 */
final class RefreshedTip {

    private RefreshedTip() {}

    /**
     * Reads one completed fetch and its destination ref into a refresh outcome.
     *
     * @param runner the git subprocess seam; never null
     * @param cloneDir the factory clone; never null
     * @param fetch the completed fetch whose delivery is in question
     * @param ref the destination ref the fetch named
     * @param name the base ref as the decision named it, for the outcome and the report
     * @param kind which namespace the base lives in
     * @return the refreshed commit, a task-level refusal, or the infrastructure arm naming what the
     *     fetch did
     * @throws BranchTipUnavailableException if the clone could not read {@code ref}
     */
    static BaseRefreshOutcome of(
            GitRunner runner, Path cloneDir, GitCommandResult fetch, String ref, String name, BaseRefKind kind) {
        if (fetch.termination() != Termination.EXITED || fetch.exitCode() != 0) {
            return undelivered(runner, cloneDir, fetch, name, kind);
        }
        // This method is only ever called with a completed fetch, so a delivery here always came
        // from origin (design D2 of signal-outage-gate-on-origin-contact).
        // Implements FR1 of signal-outage-gate-on-origin-contact.
        return new RefLookup(runner)
                .commit(cloneDir, ref)
                .<BaseRefreshOutcome>map(
                        commit -> new BaseRefreshOutcome.Refreshed(name, commit, kind, OriginContact.CONTACTED))
                .orElseGet(() -> new BaseRefreshOutcome.Unavailable(UntrustedText.factory(
                        "the " + label(kind) + " fetch of " + name + " reported success but left no " + ref)));
    }

    /**
     * Which failure class a fetch that delivered no object belongs to, once the ref itself is known
     * to have failed to arrive — see {@link OriginProbe}'s own doc for why the probe, not git's exit
     * detail, is the evidence.
     */
    private static BaseRefreshOutcome undelivered(
            GitRunner runner, Path cloneDir, GitCommandResult fetch, String name, BaseRefKind kind) {
        // Asked first, before the probe (design D4 of own-git-transfer-argv): a refused object is a
        // fact about origin's history, decided from the stderr alone, so no round trip is spent
        // learning whether origin answers — it did.
        Optional<FetchRefusal> refusal = FetchRefusal.parse(fetch.stderr());
        if (refusal.isPresent()) {
            return new BaseRefreshOutcome.Refused(
                    refusal.get().refusalOfBase("The base " + label(kind) + " '" + name + "' was found on origin"));
        }
        if (fetch.termination() != Termination.EXITED || !new OriginProbe(runner).answers(cloneDir)) {
            return new BaseRefreshOutcome.Unavailable(fetch.failureDetail(label(kind) + " fetch of " + name));
        }
        return new BaseRefreshOutcome.Refused(UndeliveredBase.ofRef(
                fetch.failureDetail(label(kind) + " fetch of " + name),
                "The base " + label(kind) + " '" + name
                        + "' was found on origin, which is reachable, but the fetch did not deliver it",
                "the credentials and the access to this " + label(kind)));
    }

    /** The word a report calls a base of this kind by, for a branch or a tag. */
    static String label(BaseRefKind kind) {
        return kind == BaseRefKind.TAG ? "tag" : "branch";
    }
}
