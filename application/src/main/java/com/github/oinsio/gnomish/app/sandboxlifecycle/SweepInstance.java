package com.github.oinsio.gnomish.app.sandboxlifecycle;

import com.github.oinsio.gnomish.app.port.tracker.InstanceId;

/**
 * "This instance" for the ownership verdict: the process's one instance id, the one its claims are
 * issued under and its objects stamped with (design D14 as amended, D18 of
 * harden-verification-integrity). Read when a pass runs, never when the pass is built: a pass may be
 * built in a bean constructor, before the project — and so the id — is resolved.
 *
 * <p>Implements FR11, FR12 of harden-verification-integrity.
 */
@FunctionalInterface
public interface SweepInstance {

    /**
     * This process's instance id.
     *
     * @return the id; never null
     */
    InstanceId instanceId();
}
