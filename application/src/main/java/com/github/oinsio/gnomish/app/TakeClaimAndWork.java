package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.lease.ClaimBeat;
import com.github.oinsio.gnomish.app.port.git.TaskGit;
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult;
import com.github.oinsio.gnomish.app.port.tracker.InstanceId;
import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.app.port.tracker.Tracker;
import com.github.oinsio.gnomish.app.take.RecordedStateRead;
import com.github.oinsio.gnomish.app.take.TakeCrashAbort;
import com.github.oinsio.gnomish.app.take.TakeQuarantinePark;
import com.github.oinsio.gnomish.app.take.TakeResult;
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch;
import com.github.oinsio.gnomish.status.PickupHolder;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.Optional;

/**
 * The shared "claim, then either create or resume the branch" logic behind both take entry points
 * (FR9, FR10, D3): {@code tracker.claim(ref, instanceId)}, and on {@link ClaimResult.Acquired}
 * checks via the {@link com.github.oinsio.gnomish.app.port.git.TaskBranchGit} port whether a branch already exists for the task — if not,
 * delegates to {@link TakeFreshClaim#claim} (first-ever claim); if one exists, delegates to {@link
 * TakeDispositionResume#resumeExisting} (resume from the recorded outcome, in whichever execution
 * mode the run resolves to). On {@link
 * ClaimResult.Held} returns {@link #refuseHeld}, naming the current holder.
 *
 * <p>Extracted out of {@link TakeDisposition} (task 5.9) so bare auto mode (task 5.10) can reuse
 * the identical claim-and-dispatch sequence without duplicating it; explicit mode's {@link
 * TakeDisposition#dispose} still delegates here for its {@code Ready} case. It owns that sequence
 * and the claim lifecycle around it, holding the slot's equipment as fields built once from the
 * {@link SlotWiring} rather than receiving it on every call (D2 of introduce-slot-wiring).
 *
 * <p>The class and {@link #workClaimed} are {@code public} — the only members widened beyond this
 * package's usual package-private convention (see the sibling {@code Take*} claim/resume helpers) —
 * so {@code com.github.oinsio.gnomish.app.serve.TakeSlotRunner} (task 4.3 of add-factory-serve)
 * can invoke the identical "already-claimed, dispatch the take cycle" sequence a {@code serve} slot
 * needs, without duplicating this logic or relocating scheduler code out of its established {@code
 * app.serve} package. {@link #workClaimed} is the one entry that turns a claimed ref into its
 * order (FR6 of collapse-composition-roots); {@link #claimAndWork} and {@link #dispatchAfterClaim}
 * stay package-private: no caller outside {@code app} claims fresh itself or holds an order built
 * elsewhere.
 *
 * <p>This class owns the claim, heartbeat and tenure lifecycle only; WHERE the work runs —
 * fresh claim or resume, host or container — is {@link TakeWorkRouter}'s job, and where a failure
 * of the claimed run goes is {@link ClaimedRunFailureDispatch}'s; both are instances this class
 * builds once from the slot's {@link SlotWiring} and holds (D2 of introduce-slot-wiring).
 *
 * <p>Implements FR9, FR10, D3 of add-tracker-port. Implements FR1, M2 of add-factory-serve.
 * Implements FR4, FR5 of introduce-slot-wiring.
 */
public final class TakeClaimAndWork {

    private final TaskGit git;
    private final ClaimBeat heartbeat;
    private final ClaimedRunFailureDispatch failures;
    private final TakeWorkRouter router;
    private final PickupHolder pickups;

    TakeClaimAndWork(
            SlotWiring wiring, TakeResumeRunner resumeRunner, TakeContainerResumeRunner containerResumeRunner) {
        this.git = wiring.git();
        this.heartbeat = wiring.tenure().beat();
        // One read of the recorded state for both failure arms (design D14 of
        // fix-untruthful-operator-reports).
        var states = new RecordedStateRead(wiring.git().store());
        this.failures = new ClaimedRunFailureDispatch(
                new TakeCrashAbort(wiring.abort(), states), new TakeQuarantinePark(states), wiring.providerHolds());
        this.router = new TakeWorkRouter(wiring, resumeRunner, containerResumeRunner);
        this.pickups = wiring.pickups();
    }

    /**
     * Claims the order's task and, on success, either starts a fresh claim or resumes an
     * existing branch (see class javadoc). On a lost claim race, returns {@link #refuseHeld}.
     *
     * <p>Callers that already hold a successful {@link ClaimResult.Acquired} for this ref (bare
     * auto mode, task 5.10 — it claims once while walking the eligible queue) should call {@link
     * #dispatchAfterClaim} directly instead, to avoid claiming twice.
     *
     * <p>Implements FR9, FR10, D3 of add-tracker-port.
     */
    TakeResult claimAndWork(TakeOrder order) {
        ClaimResult claim =
                order.tracker().claim(order.ref(), order.instanceId().value());
        if (claim instanceof ClaimResult.Held(String otherInstance)) {
            return refuseHeld(otherInstance);
        }
        return dispatchAfterClaim(order);
    }

    /**
     * Fetches the task this caller has already claimed, builds its order and dispatches it
     * through {@link #dispatchAfterClaim} — the one place a {@link TakeOrder} is assembled for an
     * already-claimed task (FR6 of collapse-composition-roots), shared by bare take's claim walk
     * and the serve slot runner. The claimed task exists only from this fetch on, so the fetch is
     * part of the sequence rather than the caller's. Setting the MDC key, the claim anchor log and
     * the task summary stay with the callers: those differ by mode.
     *
     * <p>Implements FR6 of collapse-composition-roots.
     *
     * @param run the invocation's run order
     * @param claimed the ref this caller holds a successful claim on
     * @param tracker the tracker the claim was taken through
     * @param instanceId this factory instance's identity
     * @return the terminal result of the dispatched take cycle
     */
    public TakeResult workClaimed(RunOrder run, TaskRef claimed, Tracker tracker, InstanceId instanceId) {
        return dispatchAfterClaim(new TakeOrder(run, tracker.fetchTask(claimed), tracker, instanceId));
    }

    /**
     * Dispatches a fresh claim or an existing-branch resume for the order's task,
     * assuming the caller already holds a successful claim on it (see {@link #claimAndWork}'s
     * javadoc for when to call this directly instead).
     *
     * <p>Because a claim is already held here, any uncaught {@link RuntimeException} of the work
     * this dispatches is a failure of a claimed run; where it goes — rethrown after a release,
     * parked, released on an outage, or funnelled into the abort protocol — is decided by {@link
     * ClaimedRunFailureDispatch} (FR14, D16 of add-tracker-port; FR15 of
     * harden-task-branch-contract; FR9 of add-base-ref-resolution). A claim that never succeeds is
     * a pre-claim failure handled one layer up (exit 1) and never reaches this method.
     *
     * <p>The instance heartbeat lifecycle is anchored here (task 6.1 of add-claim-heartbeat, FR1):
     * this is the single choke point every claim-holding path reaches — explicit {@code Ready} via
     * {@link #claimAndWork}, explicit resume, and bare-auto's own pre-held claim — so {@link
     * ClaimBeat#register} is called the instant a claim is held (starting the beat thread on the
     * first claim) and {@link ClaimBeat#unregister} in a {@code finally}, stopping the beats at any
     * terminal result, exception, or crash-abort. A path that never holds a claim (a lost race,
     * an empty queue) never reaches this method, so it never beats.
     *
     * <p>The tenure's own lifetime is anchored to the same bracket (FR13 of
     * harden-task-branch-contract): the {@link com.github.oinsio.gnomish.app.lease.ClaimEpochBook}
     * entry the claim recorded is forgotten in that same {@code finally}, so every commit made
     * under the claim — including the receipt and cleanup commits that run <em>after</em> the
     * terminal tracker write, behind a confirmed effect — carries the tenure's epoch as its
     * provenance. {@link com.github.oinsio.gnomish.app.lease.EpochRecordingTracker} still
     * ends a tenure early on the two events that mean the claim is genuinely no longer ours: a
     * {@code release}, and a beat reporting the claim gone.
     *
     * <p>The pickup starts here too (design D3 of fix-untruthful-operator-reports): the same choke
     * point is the first place every claim-holding path of {@code take} and {@code serve} reaches,
     * and no engine run of the claim can start before it, so the holder drops whatever an earlier
     * pickup of the task left in this process before the router can start the engine.
     *
     * <p>Implements FR9, FR10, FR14, D3, D16 of add-tracker-port; FR1 of add-claim-heartbeat; FR1
     * of add-factory-serve; FR15 of harden-task-branch-contract; FR9 of add-base-ref-resolution;
     * FR13, D16 of harden-verification-integrity; FR5 of fix-untruthful-operator-reports.
     */
    TakeResult dispatchAfterClaim(TakeOrder order) {
        TaskRef ref = order.ref();
        pickups.pickupStarted(ref.id());
        // D16 of harden-verification-integrity: the beat is registered under the epoch the book
        // recorded for this claim, read once here, so a lost claim is written under this tenure
        // whatever the book holds later. Every claiming command's tracker records the epoch before
        // the claim returns (TrackerWiring.resolveTracker); a book with no entry is a claimless
        // fixture's, whose claim has no tenure to beat under.
        Optional<ClaimEpoch> tenure = git.epochs().epochFor(ref.id());
        tenure.ifPresent(epoch -> heartbeat.register(ref, epoch));
        try {
            return router.locateAndWork(order);
        } catch (RuntimeException failure) {
            return failures.onFailure(order, failure);
        } finally {
            heartbeat.unregister(ref);
            // FR13 of harden-task-branch-contract: the tenure ends HERE, not at the terminal
            // tracker write, because the receipt and cleanup commits of park/finish run after that
            // write and still belong to this tenure — forgetting the epoch earlier left the last
            // commit of every tenure without the provenance naming who wrote it. Beats and tenure
            // end together: past this point nothing more is written under this claim. The tenure
            // ended is this run's, by its epoch (D16 of harden-verification-integrity): a later
            // tenure of the same task the book may hold by now stays.
            tenure.ifPresent(epoch -> git.epochs().ended(ref.id(), epoch));
        }
    }

    /**
     * Refuses a task already held by another instance (FR9, UX2), naming the holder.
     *
     * <p>Implements FR9, UX2 of add-tracker-port.
     */
    static TakeResult refuseHeld(String holder) {
        return new TakeResult.Skipped(
                UntrustedText.factory("Task is claimed by another instance (" + holder + ") — refusing to take it."));
    }
}
