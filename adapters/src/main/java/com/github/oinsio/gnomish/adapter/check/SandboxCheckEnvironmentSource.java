package com.github.oinsio.gnomish.adapter.check;

import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource;
import com.github.oinsio.gnomish.app.port.check.FreshBoxSource;
import com.github.oinsio.gnomish.app.workspace.RecordedAttemptCommitWorkspace;
import com.github.oinsio.gnomish.domain.engine.port.Workspace;
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import com.github.oinsio.gnomish.sandbox.environment.ContainerEnvironments;
import com.github.oinsio.gnomish.sandbox.environment.SelfCheckFailedException;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The sandboxed {@link CheckEnvironmentSource} (FR13, the integration pass of
 * add-sandbox-core): {@code verify-in: same-box} checks (the default) run in
 * the round's box — released as a no-op, the run's round box owns it, and task
 * 4.4 of harden-verification-integrity deletes the arm (design D11);
 * {@code verify-in: fresh-box} checks run in a fresh environment materialized
 * (and self-checked, FR8) from the attempt commit carried by the {@link
 * RecordedAttemptCommitWorkspace}, proving branch self-sufficiency — disposed on
 * release. A failed fresh-box materialization (guard, runtime, self-check)
 * surfaces as {@link CheckEnvironmentUnavailableException} → {@code
 * CannotVerify}: an infrastructure failure, no stage attempt burned (NFR-R1).
 *
 * <p>A fresh box whose <em>self-check</em> failed is the one materialize failure that is not
 * disposed (FR3 of polish-sandbox-forensics): the container adapter has already stopped and kept
 * it so an operator can inspect why the cage check refused it, and disposing it here would
 * destroy that evidence. Its retention is bounded by the existing {@code sandbox-lifecycle}
 * sweep, as for any other kept environment of its role.
 *
 * <p>It is also the {@link FreshBoxSource} of a {@code program} verdict check (design D6, D11 as
 * amended 2026-11-14 of migrate-verify-to-executor-contract): one fresh box per request, at the
 * attempt commit the binding names, its guard admitting the operator's sandbox egress and that one
 * executor's grant — materialized and released exactly as a {@code fresh-box} command check's.
 *
 * <p>Implements FR8, FR13, NFR-R1 of add-sandbox-core; FR3 of polish-sandbox-forensics; FR3, FR11,
 * NFR-S1 of migrate-verify-to-executor-contract.
 */
public final class SandboxCheckEnvironmentSource implements CheckEnvironmentSource, FreshBoxSource {

    private final Supplier<TaskExecutionEnvironment> roundBox;
    private final Supplier<TaskExecutionEnvironment> freshEnvironments;
    private final Function<List<String>, TaskExecutionEnvironment> grantedEnvironments;
    private final String branch;

    /**
     * @param roundBox the box of the round in flight, serving same-box checks; never null
     * @param environments the per-task environment construction seam for fresh boxes; never null
     * @param branch the task branch fresh boxes materialize from; never blank
     */
    public SandboxCheckEnvironmentSource(
            Supplier<TaskExecutionEnvironment> roundBox, ContainerEnvironments environments, String branch) {
        this(roundBox, environments::verificationEnvironment, environments::verificationEnvironment, branch);
    }

    /**
     * Testing seam (package-private): the same source with the fresh-box environments supplied by
     * the caller, so a spec can drive the fresh-box lifecycle (materialize failure → dispose →
     * {@link CheckEnvironmentUnavailableException}) against a fake environment — {@link
     * ContainerEnvironments} is a final Docker-backed class that cannot be faked directly.
     * Production always goes through the public constructor.
     *
     * @param freshEnvironments the fresh box of a {@code fresh-box} command check
     * @param grantedEnvironments the fresh box of a {@code program} check, by the executor's grant
     */
    SandboxCheckEnvironmentSource(
            Supplier<TaskExecutionEnvironment> roundBox,
            Supplier<TaskExecutionEnvironment> freshEnvironments,
            Function<List<String>, TaskExecutionEnvironment> grantedEnvironments,
            String branch) {
        this.roundBox = roundBox;
        this.freshEnvironments = freshEnvironments;
        this.grantedEnvironments = grantedEnvironments;
        this.branch = branch;
    }

    @Override
    public Acquired acquire(VerifyCheck.Executor check, Workspace workspace) {
        return switch (check.verifyIn()) {
            case SAME_BOX -> leased();
            case FRESH_BOX -> freshBox(workspace);
        };
    }

    private Acquired leased() {
        TaskExecutionEnvironment environment = roundBox.get();
        return new Acquired() {

            @Override
            public TaskExecutionEnvironment environment() {
                return environment;
            }

            @Override
            public void close() {
                // The run's round box owns the round environment's lifecycle; nothing to release.
            }
        };
    }

    private Acquired freshBox(Workspace workspace) {
        if (!(workspace instanceof RecordedAttemptCommitWorkspace attemptWorkspace)) {
            throw new CheckEnvironmentUnavailableException(
                    "verify-in: fresh-box requires an attempt-commit workspace, got "
                            + workspace.getClass().getName());
        }
        return materialized(freshEnvironments.get(), attemptWorkspace.attemptCommitSha());
    }

    @Override
    public Acquired freshBox(String attemptCommit, List<String> egress) {
        return materialized(grantedEnvironments.apply(egress), attemptCommit);
    }

    private Acquired materialized(TaskExecutionEnvironment fresh, String attemptCommit) {
        try {
            fresh.materialize(branch, attemptCommit);
        } catch (SelfCheckFailedException e) {
            // FR3 of polish-sandbox-forensics: the box the self-check rejected IS the evidence —
            // the adapter already stopped and kept it, so disposing it here would destroy exactly
            // what the operator needs. Every other materialize failure still disposes below.
            throw new CheckEnvironmentUnavailableException("fresh-box environment could not be materialized: " + e, e);
        } catch (RuntimeException e) {
            fresh.dispose();
            throw new CheckEnvironmentUnavailableException("fresh-box environment could not be materialized: " + e, e);
        }
        return new Acquired() {

            @Override
            public TaskExecutionEnvironment environment() {
                return fresh;
            }

            @Override
            public void close() {
                fresh.dispose();
            }
        };
    }
}
