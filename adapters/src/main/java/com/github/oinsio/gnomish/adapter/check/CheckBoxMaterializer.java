package com.github.oinsio.gnomish.adapter.check;

import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentUnavailableException;
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentUnavailableException.Unavailability;
import com.github.oinsio.gnomish.domain.engine.port.RunEndingRefusal;
import com.github.oinsio.gnomish.sandbox.EnvironmentLaw;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import com.github.oinsio.gnomish.sandbox.environment.SelfCheckFailedException;

/**
 * Prepares every box {@link SandboxCheckEnvironmentSource} creates — the chain's verification box
 * and each verdict request's box: materialized from the task branch at the attempt commit, then
 * sealed with the run's law right after (design D8 as amended 2026-12-04 of
 * harden-verification-integrity). Each failure is typed apart by its {@link Unavailability} (design
 * D13 of add-decision-arbiter): a failed self-check leaves the box undisposed, kept by the adapter as
 * evidence (FR3 of polish-sandbox-forensics); a box not created or a law not sealed is disposed; a
 * run-ending refusal — the runtime's too little free space among them — leaves unwrapped, the run's
 * and never this box's (design D17 as amended of harden-verification-integrity; D3 of
 * add-subscription-limit-gate).
 *
 * <p>Implements FR8, NFR-R1 of add-sandbox-core; FR3 of polish-sandbox-forensics; FR1, FR14 of
 * harden-verification-integrity; FR4 of add-subscription-limit-gate.
 */
final class CheckBoxMaterializer {

    private final String branch;
    private final EnvironmentLaw law;

    /**
     * @param branch the task branch every box materializes from; never blank
     * @param law the run's opened law, sealed into every box; never null
     */
    CheckBoxMaterializer(String branch, EnvironmentLaw law) {
        this.branch = branch;
        this.law = law;
    }

    /**
     * Materializes and seals {@code fresh} at {@code attemptCommit}.
     *
     * @throws CheckEnvironmentUnavailableException typed by what failed
     */
    TaskExecutionEnvironment materialized(TaskExecutionEnvironment fresh, String attemptCommit) {
        try {
            fresh.materialize(branch, attemptCommit);
        } catch (SelfCheckFailedException e) {
            throw unavailable(Unavailability.SELF_CHECK_FAILED, e);
        } catch (RuntimeException e) {
            throw disposed(fresh, Unavailability.BOX_NOT_CREATED, e);
        }
        try {
            law.seal(fresh);
        } catch (RuntimeException e) {
            throw disposed(fresh, Unavailability.LAW_NOT_SEALED, e);
        }
        return fresh;
    }

    private static RuntimeException disposed(
            TaskExecutionEnvironment fresh, Unavailability unavailability, RuntimeException e) {
        fresh.dispose();
        return e instanceof RunEndingRefusal refused ? refused : unavailable(unavailability, e);
    }

    private static CheckEnvironmentUnavailableException unavailable(Unavailability unavailability, Exception e) {
        return new CheckEnvironmentUnavailableException(unavailability, "check box could not be materialized: " + e, e);
    }
}
