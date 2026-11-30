package com.github.oinsio.gnomish.adapter.check;

import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource;
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace;
import com.github.oinsio.gnomish.domain.engine.AttemptKey;
import com.github.oinsio.gnomish.domain.engine.port.Workspace;
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck;
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import com.github.oinsio.gnomish.sandbox.environment.HostTaskExecutionEnvironment;
import com.github.oinsio.gnomish.subprocess.ProcessLaunch;
import java.time.InstantSource;

/**
 * The host-mode {@link CheckEnvironmentSource} (G4, D20: host isolation
 * mechanics unchanged): a fresh {@link HostTaskExecutionEnvironment}
 * materialized over the {@link DirectoryWorkspace} root per check, disposed
 * after — exactly the flow {@link ShellCommandCheckRunner} inlined before the
 * seam existed. The freshness knob is host-inapplicable: host mode has no box
 * to be fresh of, so {@code verify-in} is ignored here by design (FR13 applies
 * to sandboxed modes). Nothing outlives a check, so the end of a chain releases nothing.
 *
 * <p>Implements FR2, FR4 of add-sandbox-core; FR8 of harden-verification-integrity.
 */
record HostCheckEnvironmentSource(InstantSource clock, ChildEnvAllowlist childEnv) implements CheckEnvironmentSource {

    @Override
    public Acquired acquire(VerifyCheck.Executor check, Workspace workspace) {
        if (!(workspace instanceof DirectoryWorkspace directoryWorkspace)) {
            throw new CheckEnvironmentUnavailableException("command check requires a DirectoryWorkspace, got "
                    + workspace.getClass().getName());
        }
        var environment =
                new HostTaskExecutionEnvironment(directoryWorkspace.root(), clock, childEnv, ProcessLaunch.grouped());
        environment.materialize("workspace:" + directoryWorkspace.root().getFileName(), null);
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
}
