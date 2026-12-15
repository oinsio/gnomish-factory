package com.github.oinsio.gnomish.adapter.check

import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.port.Workspace
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.sandbox.environment.HostTaskExecutionEnvironment
import com.github.oinsio.gnomish.subprocess.ProcessLaunch
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import java.nio.file.Path
import java.time.InstantSource

/**
 * A {@link CheckEnvironmentSource} that serves every command check from one fixed directory,
 * ignoring the {@link Workspace} it is handed.
 *
 * <p>It exists for a real modelling constraint, not for convenience. A verify chain has exactly one
 * workspace, and the two default consumers want different subtypes of it: {@code
 * HostCheckEnvironmentSource} requires a {@code DirectoryWorkspace}, while the github check client
 * requires an {@code RecordedAttemptCommitWorkspace} to know which commit to ask the platform about. In
 * production that tension is resolved by {@code SandboxCheckEnvironmentSource}, which serves the
 * command check from the attempt's verification box while the workspace stays an {@code
 * RecordedAttemptCommitWorkspace} — so a mixed chain really is supported, but only over Docker. This stands
 * in for the box so the acceptance chain stays in-process; each check's environment is disposed at
 * its own close, so the end of a chain releases nothing.
 */
class TempDirCheckEnvironments implements CheckEnvironmentSource {

    private final Path directory
    private final InstantSource clock

    TempDirCheckEnvironments(Path directory, InstantSource clock) {
        this.directory = directory
        this.clock = clock
    }

    @Override
    Acquired acquire(VerifyCheck.Executor check, Workspace workspace) {
        def environment = new HostTaskExecutionEnvironment(directory, clock, TestChildEnvironment.hostAllowlist(), ProcessLaunch.grouped())
        environment.materialize('acceptance', null)
        new Acquired() {

                    @Override
                    TaskExecutionEnvironment environment() {
                        environment
                    }

                    @Override
                    void close() {
                        environment.dispose()
                    }
                }
    }

    @Override
    void chainEnded(AttemptKey key) {
        // Nothing is held across a chain: each check's environment was disposed at its close.
    }

    /** A host stand-in for the box holds no guard: no denial to read. */
    @Override
    List<Denial> heldBoxDenials() {
        []
    }
}
