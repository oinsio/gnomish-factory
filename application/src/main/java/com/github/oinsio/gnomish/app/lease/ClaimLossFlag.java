package com.github.oinsio.gnomish.app.lease;

import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The cross-thread hand-off for a lost claim (design D7, FR8): the {@link ClaimLostSink}
 * implementation the beat thread writes and the engine thread reads. When a beat answers
 * {@link com.github.oinsio.gnomish.app.port.tracker.HeartbeatResult.ClaimGone} the heartbeat calls
 * {@link #claimLost(TaskRef, ClaimEpoch)} on THIS instance; the take run polls {@link
 * #isLost(TaskRef, ClaimEpoch)} at each round boundary — the two touch the record from different
 * threads, so it is held in a concurrent map.
 *
 * <p><b>Keyed by tenure</b> (design D16 of harden-verification-integrity): a record names the task
 * and the claim epoch of the tenure it was observed for. The beat writes under the epoch captured
 * when the claim was registered for beating ({@link ClaimBeat#register}), the {@code serve} shutdown
 * under the same captured epoch, and a run reads under the epoch its tenure book recorded for it. A
 * task claimed again by this instance therefore reads nothing its former tenure wrote, and a former
 * tenure's late answer lands under the former epoch. Recording is idempotent and one-way within a
 * tenure: a claim once gone does not come back.
 *
 * <p><b>The reaction.</b> A recorded loss means the run stops at its NEAREST round boundary exactly
 * as it reacts to a revocation (design D7 of add-claim-heartbeat): {@code ClaimBoundaryCheck}
 * consults the record after each durable write and a hit throws the same {@code
 * RevocationDetectedException}, handled by {@code RevocationHandler} — salvage, best-effort push, a
 * "work stopped" note, {@code release}; never {@code park}, {@code finish} or {@code recordAbort}
 * (FR8).
 *
 * <p><b>The second, weaker state: unconfirmed (FR13 of harden-task-branch-contract).</b> A claim
 * whose beats have been failing past the lost-detection threshold is not known to be lost, but no
 * longer known to be held either: the run freezes its writes at the next boundary until it
 * re-verifies. Unlike a loss it is reversible in both directions — a beat that lands clears it, and
 * a boundary re-verification that finds the claim still ours clears it too — so it is held in its
 * own set, keyed by task alone: clearing is its own way out, so it carries nothing from one tenure
 * into the next (design D16). The freeze threshold is strictly earlier than the reaper's
 * reassignment threshold, so a holder stops writing before another instance can be handed the task.
 *
 * <p>Implements FR8 of add-claim-heartbeat. Implements FR13 of harden-task-branch-contract.
 * Implements FR13 of harden-verification-integrity.
 */
public final class ClaimLossFlag implements ClaimLostSink {

    /**
     * The message the boundary folds into the revocation it throws for a heartbeat-detected loss;
     * the reason {@link #claimLost(TaskRef, ClaimEpoch)} (no explicit reason) records
     * (add-claim-heartbeat, FR8).
     */
    static final String DEFAULT_REASON = "claim marker gone (heartbeat reported loss)";

    private final Map<Tenure, String> lost = new ConcurrentHashMap<>();
    private final Set<TaskRef> unconfirmed = ConcurrentHashMap.newKeySet();

    /**
     * Records that {@code ref}'s claim is lost for the tenure {@code epoch} names, called by the
     * beat thread when a beat answered {@code ClaimGone}. Equivalent to {@link #claimLost(TaskRef,
     * ClaimEpoch, String)} with {@link #DEFAULT_REASON}.
     *
     * <p>Implements FR8 of add-claim-heartbeat; FR13 of harden-verification-integrity.
     *
     * @param ref the task whose claim was lost; never null
     * @param epoch the epoch of the tenure the beat was made for; never null
     */
    @Override
    public void claimLost(TaskRef ref, ClaimEpoch epoch) {
        claimLost(ref, epoch, DEFAULT_REASON);
    }

    /**
     * Records that {@code ref}'s claim is lost for the tenure {@code epoch} names, for a
     * caller-supplied {@code reason} — used by the {@code serve} shutdown (FR11, D9 of
     * add-factory-serve) to word a graceful stop rather than a loss. Only the FIRST reason recorded
     * for a tenure sticks.
     *
     * <p>Implements FR8 of add-claim-heartbeat; FR11, D9 of add-factory-serve; FR13 of
     * harden-verification-integrity.
     *
     * @param ref the task whose claim was lost; never null
     * @param epoch the epoch of the tenure the observation was made for; never null
     * @param reason the cause folded into the round-boundary revocation message; never null
     */
    public void claimLost(TaskRef ref, ClaimEpoch epoch, String reason) {
        lost.putIfAbsent(new Tenure(ref, epoch), reason);
    }

    /**
     * Reports whether the claim of {@code ref}'s tenure {@code epoch} has been recorded lost, for the
     * take run to poll at each round boundary under the epoch its tenure book recorded for it.
     *
     * <p>Implements FR8 of add-claim-heartbeat; FR13 of harden-verification-integrity.
     *
     * @param ref the task to test; never null
     * @param epoch the epoch of the tenure the run holds; never null
     * @return {@code true} if a loss was recorded for this tenure, {@code false} otherwise
     */
    public boolean isLost(TaskRef ref, ClaimEpoch epoch) {
        return lost.containsKey(new Tenure(ref, epoch));
    }

    /**
     * The reason recorded for the loss of {@code ref}'s tenure {@code epoch}, for the boundary to
     * fold into its revocation; {@link #DEFAULT_REASON} for a tenure with no record, which never
     * surfaces since callers consult this only after {@link #isLost} answered {@code true}.
     *
     * <p>Implements FR8 of add-claim-heartbeat; FR11, D9 of add-factory-serve; FR13 of
     * harden-verification-integrity.
     *
     * @param ref the task to look up; never null
     * @param epoch the epoch of the tenure the run holds; never null
     * @return the recorded reason, or {@link #DEFAULT_REASON}
     */
    public String reason(TaskRef ref, ClaimEpoch epoch) {
        return lost.getOrDefault(new Tenure(ref, epoch), DEFAULT_REASON);
    }

    /**
     * Records that {@code ref}'s claim can no longer be confirmed, freezing the run's writes at its
     * next boundary until it re-verifies (FR13). Idempotent, and reversible by {@link
     * #claimConfirmed(TaskRef)} or {@link #confirmedByReverification(TaskRef)}.
     *
     * <p>Implements FR13 of harden-task-branch-contract.
     *
     * @param ref the task whose claim is unconfirmed; never null
     */
    @Override
    public void claimUnconfirmed(TaskRef ref) {
        unconfirmed.add(ref);
    }

    /**
     * Records that a beat confirmed {@code ref}'s claim live again, lifting the freeze (FR13).
     *
     * <p>Implements FR13 of harden-task-branch-contract.
     *
     * @param ref the task whose claim is confirmed; never null
     */
    @Override
    public void claimConfirmed(TaskRef ref) {
        unconfirmed.remove(ref);
    }

    /**
     * Lifts the freeze after the run's own boundary re-verification found the claim still ours —
     * the second way out of the frozen state, and the one that matters when the beats are still
     * failing but a single conditional read got through (FR13). Named apart from {@link
     * #claimConfirmed(TaskRef)} so the two callers stay visible: the beat thread confirms through
     * the sink, the run confirms through this.
     *
     * <p>Implements FR13 of harden-task-branch-contract.
     *
     * @param ref the task whose claim was re-verified; never null
     */
    public void confirmedByReverification(TaskRef ref) {
        unconfirmed.remove(ref);
    }

    /**
     * Reports whether {@code ref}'s claim is currently unconfirmed, for the round boundary to
     * consult before it writes anything (FR13).
     *
     * <p>Implements FR13 of harden-task-branch-contract.
     *
     * @param ref the task to test; never null
     * @return {@code true} while the holder cannot confirm the claim is live
     */
    public boolean isUnconfirmed(TaskRef ref) {
        return unconfirmed.contains(ref);
    }

    /** The key of a loss record: one task's one tenure (design D16). */
    private record Tenure(TaskRef ref, ClaimEpoch epoch) {}
}
