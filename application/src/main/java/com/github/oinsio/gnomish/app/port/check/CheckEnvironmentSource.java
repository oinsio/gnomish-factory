package com.github.oinsio.gnomish.app.port.check;

import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.port.VerifyChainEnd;
import com.github.oinsio.gnomish.domain.engine.port.Workspace;
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import java.util.List;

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
 * <p>It is also the denial source of a built-in check's try ({@link #heldBoxDenials}, design D14 of
 * fix-egress-denial-channel): a built-in runs in the box the source holds across the chain, if any.
 *
 * <p>Implements FR4, FR13 of add-sandbox-core; FR8 of harden-verification-integrity; FR14 of
 * fix-egress-denial-channel.
 */
public interface CheckEnvironmentSource extends VerifyChainEnd {

    /**
     * Acquires the environment {@code check} runs in.
     *
     * @param check the command check about to run
     * @param workspace the engine's workspace for the round under verification
     * @return the acquired environment and its release action; never null
     * @throws CheckEnvironmentUnavailableException if no environment can serve the check, typed by
     *     its unavailability — an infrastructure failure the runner maps to {@code CannotVerify}
     */
    Acquired acquire(VerifyCheck.Executor check, Workspace workspace);

    /**
     * The egress denials the box this source holds across the chain recorded since the previous
     * read, read through {@link TryDenials#of} (design D14 of fix-egress-denial-channel): the read of
     * a built-in check's try, which the check round makes before the try's release. A source that
     * holds no box — none acquired yet, the chain ended, or environments that live for one check
     * on the host — answers none.
     *
     * @return the held box's new denials, oldest first; never null, empty when the source holds none
     */
    List<Denial> heldBoxDenials();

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
