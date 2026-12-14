package com.github.oinsio.gnomish.adapter.check;

import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource;
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentUnavailableException;
import com.github.oinsio.gnomish.domain.engine.AttemptKey;
import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.port.Workspace;
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck;
import java.util.List;

/**
 * The check environment source of the installation's command runner, before any run is bound to it
 * (design D8 as amended 2026-12-04 of harden-verification-integrity): every environment a check runs
 * in is sealed with a run's law, and the installation's runner holds none, so it serves no check. A
 * Local Default of this module, never reached by a run: the one production path to a run's command
 * checks binds the run's law first ({@link ShellCommandCheckRunner#forRun}), and an acquisition that
 * arrives here anyway is refused loudly, as an environment that cannot be served.
 *
 * <p>Implements FR1 of harden-verification-integrity.
 */
record RunlessCheckEnvironments() implements CheckEnvironmentSource {

    @Override
    public Acquired acquire(VerifyCheck.Executor check, Workspace workspace) {
        throw new CheckEnvironmentUnavailableException(
                CheckEnvironmentUnavailableException.Unavailability.UNSERVABLE,
                "the command runner is bound to no run's law, so it has no environment to run a check in");
    }

    /** Nothing was acquired, so nothing is held across a chain. */
    @Override
    public void chainEnded(AttemptKey key) {}

    /** Nothing was acquired, so no box is held whose denials to read. */
    @Override
    public List<Denial> heldBoxDenials() {
        return List.of();
    }
}
