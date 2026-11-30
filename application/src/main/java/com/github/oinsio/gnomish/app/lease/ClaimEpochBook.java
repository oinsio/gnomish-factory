package com.github.oinsio.gnomish.app.lease;

import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource;
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The instance's record of the epochs its live tenures were issued (FR13): written at the one claim
 * choke point — the moment a {@link com.github.oinsio.gnomish.app.port.tracker.ClaimResult.Acquired}
 * comes back, beside {@link ClaimBeat#register} — and read by every writer that stamps a commit or a
 * tracker write with the tenure it belongs to.
 *
 * <p>Keyed by task id and mutated from more than one thread — {@code serve} claims several tasks
 * concurrently, and the writers run on the slot threads — so the map is concurrent. Entries are
 * removed when the tenure ends, in the same {@code finally} that stops the beats: a stamp made
 * after the claim was dropped would name a tenure this instance no longer holds, so the provenance
 * would be a lie. The fences against such a write live on the media — the fast-forward-only push
 * and the round-boundary revocation check — not on this record.
 *
 * <p>The book records only what the tracker issued; it never mints an epoch of its own, so a task
 * this instance never claimed answers empty rather than a fabricated token.
 *
 * <p>It is also the owner's lease (design D15 as amended 2026-11-30 of harden-verification-integrity;
 * ADR 0021 decision 7): every Docker object of a tracked run is stamped with the epoch read here at
 * its creation, and is this instance's own for exactly as long as that tenure is live, which the
 * sweep reads through {@link #liveTenures}. One bean per process, shared by every slot and the sweep
 * thread. Its writers are the claim ({@link EpochRecordingTracker}) and the tenure's end ({@code
 * TakeClaimAndWork.dispatchAfterClaim}'s {@code finally}, and a release or a lost claim through
 * {@link EpochRecordingTracker}); {@code TenureBookWriterBoundarySpec} pins them.
 *
 * <p>Implements FR13 of harden-task-branch-contract; FR12, NFR-R3 of harden-verification-integrity.
 */
public final class ClaimEpochBook implements ClaimEpochSource {

    private final Map<String, ClaimEpoch> tenures = new ConcurrentHashMap<>();

    /**
     * Records the epoch a fresh (re)claim of {@code taskId} was issued, replacing any earlier
     * tenure's epoch: a reclaim after a reap supersedes what this instance held before.
     *
     * @param taskId the tracker's original task id; never null
     * @param epoch the epoch the tracker issued with the claim; never null
     */
    public void issued(String taskId, ClaimEpoch epoch) {
        tenures.put(taskId, epoch);
    }

    /**
     * Forgets the tenure of {@code taskId} issued {@code epoch}, called when the claim is released,
     * lost, or the run ends — and only that tenure: if the book holds another epoch for the task by
     * now (a re-claim of the same task by this instance), the later tenure stays. Each caller names
     * the tenure it read before it acted, so a late answer about a former tenure cannot end the
     * present one (crash-consistency item 13: liveness by identity, design D16 of
     * harden-verification-integrity). One atomic compare-and-remove, no lock. Idempotent:
     * forgetting a tenure that is not recorded changes nothing.
     *
     * @param taskId the tracker's original task id; never null
     * @param epoch the epoch of the tenure that ended; never null
     */
    public void ended(String taskId, ClaimEpoch epoch) {
        tenures.remove(taskId, epoch);
    }

    @Override
    public Optional<ClaimEpoch> epochFor(String taskId) {
        return Optional.ofNullable(tenures.get(taskId));
    }

    /**
     * This instance's live tenures now, as one read: the sweep's read side (design D15 as amended
     * 2026-11-30, D18 of harden-verification-integrity), taken after the pass has listed the
     * objects. An object stamped with a tenure issued before the listing and not ended since is
     * held by it; one of a tenure that ended — whatever way its run ended — is not.
     *
     * @return an immutable snapshot; never null
     */
    public LiveTenures liveTenures() {
        return LiveTenures.of(Map.copyOf(tenures));
    }
}
