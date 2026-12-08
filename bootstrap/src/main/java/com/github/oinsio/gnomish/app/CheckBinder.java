package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.check.BoundCheck;

/**
 * How a check round binds its executor, once per try (design D14 of add-decision-arbiter): each
 * {@link #bind} resolves the check's registry entry to the check and its working copy in a new
 * environment — a fresh box for a program or a judge — and puts the bound executor behind the run's
 * pin-check. {@code CheckDispatch} builds it; {@link CheckRound} calls it once for a request with a
 * pending turn, and once per try of a {@code start} the retry owner issues, so a retry runs in a new
 * box rather than in the one whose guard died.
 *
 * <p>Implements FR12 of add-decision-arbiter.
 */
@FunctionalInterface
interface CheckBinder {

    /**
     * Binds the check's executor in a new environment.
     *
     * @return the pinned executor, its adoption role and the environment's release; never null
     */
    BoundCheck bind();
}
