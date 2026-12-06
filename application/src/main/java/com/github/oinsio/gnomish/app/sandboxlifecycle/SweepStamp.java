package com.github.oinsio.gnomish.app.sandboxlifecycle;

import com.github.oinsio.gnomish.domain.branch.ClaimEpoch;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import org.jspecify.annotations.Nullable;

/**
 * The instance and the claim epoch an object was stamped with, as the sweep read them off its
 * labels when it judged it (design D14 of harden-verification-integrity; {@code
 * sandbox-lifecycle}, "A sweep action names the stamp it judged"). The role, the stamp's third
 * decision field, travels beside it on the verdict as it always has.
 *
 * <p>The instance is the label's value as the runtime listed it: anyone who can create a Docker
 * object can write it, so it travels as a carrier and leaves through the exit of the plane it
 * reaches — {@code forLog()} on the log line, {@code raw()} into the ledger's machine medium. The
 * epoch is already parsed ({@link ClaimEpoch} refuses what is not a non-negative number), so it
 * needs no carrier.
 *
 * <p>Inert value data compared by content.
 *
 * <p>Implements UX4 of harden-verification-integrity.
 *
 * @param instance the instance label's value; null when the object carries none
 * @param epoch the epoch label's claim epoch; null when the object carries none readable — a
 *     {@code manual} object, a probe asked for no task, or one created before the stamp
 */
public record SweepStamp(
        @Nullable UntrustedText instance, @Nullable ClaimEpoch epoch) {

    /** The stamp of an object that carries neither label. */
    public static final SweepStamp NONE = new SweepStamp(null, null);
}
