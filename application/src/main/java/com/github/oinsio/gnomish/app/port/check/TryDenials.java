package com.github.oinsio.gnomish.app.port.check;

import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import java.util.List;

/**
 * The read of one check try's egress denials, a role its binding supplies beside the executor
 * (design D14 of fix-egress-denial-channel): the check round asks it once per try, after the
 * request and before the environment's release, because the round is the one place that still
 * holds the environment when the try ends. Each binding answers for the environment it bound in;
 * an environment that holds no guard, and an executor bound in none, answer {@link #NONE}. A box the
 * binding holds for one request is read through {@link #of}; a built-in, which runs in the box its
 * run's {@link CheckEnvironmentSource} holds across the chain, if any, through {@link
 * CheckEnvironmentSource#heldBoxDenials}, which reads that box through {@link #of} too. Two checks
 * of one box read disjoint slices: the environment's read answers only what it recorded since its
 * previous read, and the checks of a chain run one after the other.
 *
 * <p>Only the check round reads it, best-effort: a read that throws records no denial and fails no
 * check (NFR-R1).
 *
 * <p>Implements FR14, NFR-R1 of fix-egress-denial-channel.
 */
@FunctionalInterface
public interface TryDenials {

    /** The read of an executor bound in no guarded environment: it answers no denial. */
    TryDenials NONE = List::of;

    /**
     * The read of {@code environment}'s denials: the one place a check's environment is asked for them.
     *
     * @param environment the environment the try runs in; never null
     * @return the read, answering what the environment recorded since its previous read; never null
     */
    static TryDenials of(TaskExecutionEnvironment environment) {
        return environment::readDenials;
    }

    /**
     * The egress denials the try's environment recorded during the try.
     *
     * @return the denials, oldest first; never null, empty when there were none
     */
    List<Denial> read();
}
