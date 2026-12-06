package com.github.oinsio.gnomish.app.port.check;

import com.github.oinsio.gnomish.domain.engine.port.VerifyChainEnd;
import com.github.oinsio.gnomish.domain.engine.port.Workspace;
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;

/**
 * Where a {@code ShellCommandCheckRunner} check gets its execution environment
 * (the sandbox integration pass of add-sandbox-core): the host default
 * materializes a {@code HostTaskExecutionEnvironment} over the {@code
 * DirectoryWorkspace} root per check — today's behavior; the sandboxed source
 * hands every command check of an attempt one verification box created from the
 * attempt commit, in declaration order, and never the round's box (design D11 of
 * harden-verification-integrity).
 *
 * <p>It is the receiver of the engine's report that the attempt's chain ended ({@link
 * VerifyChainEnd#chainEnded}): a source holding a box across the chain disposes it there, whatever
 * the chain ended on; a source whose environments live for one check does nothing.
 *
 * <p>Implements FR4, FR13 of add-sandbox-core; FR8 of harden-verification-integrity.
 */
public interface CheckEnvironmentSource extends VerifyChainEnd {

    /**
     * Acquires the environment {@code check} runs in.
     *
     * @param check the command check about to run
     * @param workspace the engine's workspace for the round under verification
     * @return the acquired environment and its release action; never null
     * @throws RuntimeException the adapter's {@code CheckEnvironmentUnavailableException} if no
     *     environment can serve the check — an infrastructure failure the runner maps to
     *     {@code CannotVerify}
     */
    Acquired acquire(VerifyCheck.Executor check, Workspace workspace);

    /** One check's environment and its release action ({@code close} runs in a finally). */
    interface Acquired extends AutoCloseable {

        /** The environment the check's process executes in (FR4). */
        TaskExecutionEnvironment environment();

        /**
         * Releases the check's hold: disposal for a per-check environment, a no-op for the
         * verification box, which its source disposes when the chain ended.
         */
        @Override
        void close();
    }
}
