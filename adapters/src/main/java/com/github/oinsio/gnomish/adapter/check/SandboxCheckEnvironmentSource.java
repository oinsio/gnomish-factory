package com.github.oinsio.gnomish.adapter.check;

import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource;
import com.github.oinsio.gnomish.app.port.check.FreshBoxSource;
import com.github.oinsio.gnomish.app.workspace.RecordedAttemptCommitWorkspace;
import com.github.oinsio.gnomish.domain.engine.AttemptKey;
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskRefusedException;
import com.github.oinsio.gnomish.domain.engine.port.Workspace;
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck;
import com.github.oinsio.gnomish.sandbox.EnvironmentLaw;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import com.github.oinsio.gnomish.sandbox.environment.ContainerEnvironments;
import com.github.oinsio.gnomish.sandbox.environment.SelfCheckFailedException;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * The sandboxed {@link CheckEnvironmentSource} (design D11 of harden-verification-integrity): the
 * command checks of an attempt run, in declaration order, in one verification box created from the
 * attempt commit the {@link RecordedAttemptCommitWorkspace} carries — never in the round's box, so a
 * process the round left cannot reach a check, and a later check sees what an earlier one installed.
 * The source holds that box itself: a check's {@code close()} leaves it, and {@link #chainEnded}
 * disposes it, the engine's report that the attempt's chain ended whatever it ended on; the next
 * chain — the next attempt, or a resumed verification — gets a new box. One chain runs at a time per
 * run, on the engine's thread; the hold is an atomic reference so the end is seen wherever it runs.
 *
 * <p>A failed materialization (guard, runtime, self-check) surfaces as {@link
 * CheckEnvironmentUnavailableException} → {@code CannotVerify}: an infrastructure failure, no stage
 * attempt burned (NFR-R1 of add-sandbox-core), and nothing is held. A box whose <em>self-check</em>
 * failed is the one materialize failure that is not disposed (FR3 of polish-sandbox-forensics): the
 * container adapter has already stopped and kept it as evidence, and the sweep bounds its retention.
 * The runtime's too little free space is the one failure that leaves unwrapped: it is the run's
 * operator precondition, never a check's (design D17 as amended of harden-verification-integrity).
 *
 * <p>It is also the {@link FreshBoxSource} of a {@code program} or {@code judge} verdict check
 * (design D6, D11 as amended 2026-11-14 of migrate-verify-to-executor-contract): one box per
 * request, at the attempt commit the binding names, its guard admitting the operator's sandbox
 * egress and that one executor's grant — disposed at the request's close. A {@code judge} request's
 * box is built under the judge role, a {@code program} request's under the verification role (FR11
 * of harden-verification-integrity; design D14). Every box is created for
 * the attempt commit it is materialized at, its objects' served label (design D14 as amended), and
 * is sealed with the run's law right after its materialize (design D8 as amended 2026-12-04); a law
 * that cannot be sealed fails the box as a materialization does.
 *
 * <p>Implements FR8, FR13, NFR-R1 of add-sandbox-core; FR3 of polish-sandbox-forensics; FR3, FR11,
 * NFR-S1 of migrate-verify-to-executor-contract; FR1, FR8, FR11, FR14 of harden-verification-integrity.
 */
public final class SandboxCheckEnvironmentSource implements CheckEnvironmentSource, FreshBoxSource {

    private final Function<String, TaskExecutionEnvironment> verificationBoxes;
    private final RequestBoxes requestBoxes;
    private final String branch;
    private final EnvironmentLaw law;
    private final AtomicReference<@Nullable HeldBox> held = new AtomicReference<>();

    /**
     * @param environments the per-task environment construction seam; never null
     * @param branch the task branch every box materializes from; never blank
     * @param law the run's opened law, sealed into every box this source creates; never null
     */
    public SandboxCheckEnvironmentSource(ContainerEnvironments environments, String branch, EnvironmentLaw law) {
        this(
                environments::verificationEnvironment,
                new RequestBoxes(environments::verificationEnvironment, environments::judgeEnvironment),
                branch,
                law);
    }

    /**
     * Testing seam (package-private): the same source over boxes the caller supplies, since {@link
     * ContainerEnvironments} is a final Docker-backed class. Production goes through the public one.
     *
     * @param verificationBoxes the verification box of an attempt's command checks, by the attempt
     *     commit it serves
     * @param requestBoxes the box of one verdict request, by its requester's role
     */
    SandboxCheckEnvironmentSource(
            Function<String, TaskExecutionEnvironment> verificationBoxes,
            RequestBoxes requestBoxes,
            String branch,
            EnvironmentLaw law) {
        this.verificationBoxes = verificationBoxes;
        this.requestBoxes = requestBoxes;
        this.branch = branch;
        this.law = law;
    }

    /**
     * The attempt's verification box: the held one when the chain already created it, else a box
     * created and materialized at the attempt commit and held until {@link #chainEnded}.
     *
     * @throws CheckEnvironmentUnavailableException without an attempt-commit workspace, or when the
     *     box cannot be materialized
     * @throws IllegalStateException when the held box serves another attempt commit: an earlier
     *     chain's end was never reported, which the engine's {@code finally} rules out
     */
    @Override
    public Acquired acquire(VerifyCheck.Executor check, Workspace workspace) {
        if (!(workspace instanceof RecordedAttemptCommitWorkspace attemptWorkspace)) {
            throw new CheckEnvironmentUnavailableException("a command check in a box requires an attempt-commit"
                    + " workspace, got " + workspace.getClass().getName());
        }
        String attemptCommit = attemptWorkspace.attemptCommitSha();
        HeldBox current = held.get();
        if (current == null) {
            var created = materialized(verificationBoxes.apply(attemptCommit), attemptCommit);
            current = new HeldBox(attemptCommit, created);
            held.set(current);
        } else if (!current.attemptCommit().equals(attemptCommit)) {
            throw new IllegalStateException("the verification box serves attempt commit " + current.attemptCommit()
                    + ", not " + attemptCommit + ": the end of its chain was never reported");
        }
        TaskExecutionEnvironment box = current.environment();
        return new Acquired() {

            @Override
            public TaskExecutionEnvironment environment() {
                return box;
            }

            @Override
            public void close() {
                // The box outlives the check: the source disposes it when the chain ended.
            }
        };
    }

    /** Disposes the attempt's verification box, if the chain created one (design D11). */
    @Override
    public void chainEnded(AttemptKey key) {
        HeldBox ended = held.getAndSet(null);
        if (ended != null) {
            ended.environment().dispose();
        }
    }

    @Override
    public Acquired freshBox(String attemptCommit, List<String> egress) {
        return requestBox(requestBoxes.program().apply(attemptCommit, egress), attemptCommit);
    }

    @Override
    public Acquired judgeBox(String attemptCommit, List<String> egress) {
        return requestBox(requestBoxes.judge().apply(attemptCommit, egress), attemptCommit);
    }

    private Acquired requestBox(TaskExecutionEnvironment fresh, String attemptCommit) {
        var box = materialized(fresh, attemptCommit);
        return new Acquired() {

            @Override
            public TaskExecutionEnvironment environment() {
                return box;
            }

            @Override
            public void close() {
                box.dispose();
            }
        };
    }

    private TaskExecutionEnvironment materialized(TaskExecutionEnvironment fresh, String attemptCommit) {
        try {
            fresh.materialize(branch, attemptCommit);
            law.seal(fresh);
        } catch (SelfCheckFailedException e) {
            // FR3 of polish-sandbox-forensics: the box the self-check rejected IS the evidence —
            // the adapter already stopped and kept it, so disposing it here would destroy exactly
            // what the operator needs. Every other materialize failure still disposes below.
            throw new CheckEnvironmentUnavailableException("check box could not be materialized: " + e, e);
        } catch (RuntimeException e) {
            fresh.dispose();
            if (e instanceof RuntimeDiskRefusedException refused) {
                throw refused; // the run's operator precondition, never the check's (D17 as amended)
            }
            throw new CheckEnvironmentUnavailableException("check box could not be materialized: " + e, e);
        }
        return fresh;
    }

    /** The verification box the source holds across a chain, with the attempt commit it serves. */
    private record HeldBox(String attemptCommit, TaskExecutionEnvironment environment) {}

    /**
     * The box of one verdict request by its requester's role, each by the attempt commit and the
     * grant: a {@code program} request's verification box, a {@code judge} request's judge box.
     */
    record RequestBoxes(
            BiFunction<String, List<String>, TaskExecutionEnvironment> program,
            BiFunction<String, List<String>, TaskExecutionEnvironment> judge) {}
}
