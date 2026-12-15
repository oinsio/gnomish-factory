package com.github.oinsio.gnomish.adapter.check;

import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource;
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentUnavailableException;
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentUnavailableException.Unavailability;
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace;
import com.github.oinsio.gnomish.domain.engine.AttemptKey;
import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.port.Workspace;
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck;
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist;
import com.github.oinsio.gnomish.sandbox.EnvironmentLaw;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import com.github.oinsio.gnomish.sandbox.environment.HostTaskExecutionEnvironment;
import com.github.oinsio.gnomish.subprocess.ProcessLaunch;
import java.time.InstantSource;
import java.util.List;

/**
 * The host-mode {@link CheckEnvironmentSource} (G4, D20: host isolation
 * mechanics unchanged): a fresh {@link HostTaskExecutionEnvironment}
 * materialized over the {@link DirectoryWorkspace} root per check, disposed
 * after — exactly the flow {@link ShellCommandCheckRunner} inlined before the
 * seam existed. Host mode has no box, so every check gets an environment of its
 * own over the working copy. Nothing outlives a check, so the end of a chain releases nothing.
 *
 * <p>Each environment is sealed with the run's law right after its materialize (design D8 as amended
 * 2026-12-04 of harden-verification-integrity); a law that cannot be sealed leaves the check with no
 * environment, its scratch area removed — an infrastructure failure, as an unserved environment is.
 *
 * <p>Implements FR2, FR4 of add-sandbox-core; FR1, FR8 of harden-verification-integrity.
 *
 * @param clock the exec start-instant source; never null
 * @param childEnv the run's child-environment allowlist; never null
 * @param law the run's opened law; never null
 */
record HostCheckEnvironmentSource(InstantSource clock, ChildEnvAllowlist childEnv, EnvironmentLaw law)
        implements CheckEnvironmentSource {

    @Override
    public Acquired acquire(VerifyCheck.Executor check, Workspace workspace) {
        if (!(workspace instanceof DirectoryWorkspace directoryWorkspace)) {
            throw new CheckEnvironmentUnavailableException(
                    Unavailability.UNSERVABLE,
                    "command check requires a DirectoryWorkspace, got "
                            + workspace.getClass().getName());
        }
        var environment =
                new HostTaskExecutionEnvironment(directoryWorkspace.root(), clock, childEnv, ProcessLaunch.grouped());
        environment.materialize("workspace:" + directoryWorkspace.root().getFileName(), null);
        try {
            law.seal(environment);
        } catch (RuntimeException e) {
            environment.dispose();
            throw new CheckEnvironmentUnavailableException(
                    Unavailability.LAW_NOT_SEALED, "the run's law could not be sealed: " + e, e);
        }
        return new Acquired() {

            @Override
            public TaskExecutionEnvironment environment() {
                return environment;
            }

            @Override
            public void close() {
                environment.dispose();
            }
        };
    }

    /** Nothing is held across a chain: each check's environment was disposed at its own close. */
    @Override
    public void chainEnded(AttemptKey key) {}

    /** Host mode has no box and no guard: a check on the host records no denial (D14 of fix-egress-denial-channel). */
    @Override
    public List<Denial> heldBoxDenials() {
        return List.of();
    }
}
