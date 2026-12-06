package com.github.oinsio.gnomish.app.lease;

import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch;
import java.util.Optional;

/**
 * The register/unregister lifecycle seam the take run drives (task 6.1, design D3): the narrow view
 * of {@link InstanceHeartbeat} the claim choke point depends on, so the take path can start beating
 * a claim the instant it is acquired and stop beating it at the terminal result — without depending
 * on the whole beat-thread mechanism. {@link InstanceHeartbeat} is the production realization;
 * {@link #NONE} is the no-op used by call sites that hold no claim to beat (the disposition/bare-auto
 * unit specs), mirroring {@link ReaperDuty#NONE} in this same package.
 *
 * <p>A claim is registered with the epoch of its tenure, read from the tenure book by the claim
 * choke point after the claim was issued (design D16 of harden-verification-integrity). The beat
 * keeps that epoch with the held claim and writes a lost claim under it; the {@code serve} shutdown
 * reads it back through {@link #epochOf}, so both writers of the claim-loss record name the tenure
 * the observation was made for, whatever the book holds by the time they write.
 *
 * <p>Implements FR1 of add-claim-heartbeat; FR13 of harden-verification-integrity.
 */
public interface ClaimBeat {

    /** The no-op lifecycle used where no heartbeat runs (a claimless unit spec). */
    ClaimBeat NONE = new ClaimBeat() {
        @Override
        public void register(TaskRef ref, ClaimEpoch epoch) {}

        @Override
        public void unregister(TaskRef ref) {}

        @Override
        public Optional<ClaimEpoch> epochOf(TaskRef ref) {
            return Optional.empty();
        }
    };

    /**
     * Begins beating {@code ref} under the tenure {@code epoch} names, called the instant the claim
     * is acquired; starts the beat thread on the first claim (FR1).
     *
     * <p>Implements FR1 of add-claim-heartbeat; FR13 of harden-verification-integrity.
     *
     * @param ref the just-claimed task to begin beating; never null
     * @param epoch the epoch the tracker issued the claim with, as the tenure book recorded it;
     *     never null
     */
    void register(TaskRef ref, ClaimEpoch epoch);

    /**
     * Stops beating {@code ref}, called at the terminal result, an exception, or a lost claim; the
     * beat thread stops itself after the next tick that finds no claim held (FR1).
     *
     * <p>Implements FR1 of add-claim-heartbeat.
     *
     * @param ref the task to stop beating; never null
     */
    void unregister(TaskRef ref);

    /**
     * The epoch {@code ref}'s claim was registered under, while it is held — the captured epoch the
     * {@code serve} shutdown writes its stop under (design D16 of harden-verification-integrity).
     *
     * <p>Implements FR13 of harden-verification-integrity.
     *
     * @param ref the task to look up; never null
     * @return the registered epoch, or empty when {@code ref} is not held
     */
    Optional<ClaimEpoch> epochOf(TaskRef ref);
}
