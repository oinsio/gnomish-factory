package com.github.oinsio.gnomish.app.lease;

import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch;

/**
 * One claim the heartbeat beats, together with the epoch of the tenure it was registered for
 * (design D16 of harden-verification-integrity): the epoch is captured once, at {@link
 * ClaimBeat#register}, so a beat's answer is written under the tenure the beat was made for, even
 * when it arrives after the same task was claimed again.
 *
 * <p>Implements FR13 of harden-verification-integrity.
 *
 * @param ref the beaten task; never null
 * @param epoch the epoch of the tenure the claim was registered under; never null
 */
record HeldClaim(TaskRef ref, ClaimEpoch epoch) {}
