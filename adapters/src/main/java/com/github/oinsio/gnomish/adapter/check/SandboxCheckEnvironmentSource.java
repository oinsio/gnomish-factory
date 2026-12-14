package com.github.oinsio.gnomish.adapter.check;

import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource;
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentUnavailableException;
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentUnavailableException.Unavailability;
import com.github.oinsio.gnomish.app.port.check.FreshBoxSource;
import com.github.oinsio.gnomish.app.port.check.TryDenials;
import com.github.oinsio.gnomish.app.workspace.RecordedAttemptCommitWorkspace;
import com.github.oinsio.gnomish.domain.engine.AttemptKey;
import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.port.RunEndingRefusal;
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
 * <p>A failed materialization surfaces as {@link CheckEnvironmentUnavailableException} typed by
 * its {@link Unavailability} — the runtime, the self-check, the law seal (design D13 of
 * add-decision-arbiter) — an infrastructure failure, no stage attempt burned (NFR-R1 of
 * add-sandbox-core), nothing held. A box whose self-check failed is not disposed: the adapter kept
 * it as evidence (FR3 of polish-sandbox-forensics). The runtime's too little free space leaves
 * unwrapped, the run's operator precondition (design D17 as amended of harden-verification-integrity).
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
 * NFR-S1 of migrate-verify-to-executor-contract; FR1, FR8, FR11, FR14 of harden-verification-integrity; FR4 of add-subscription-limit-gate;
 * FR14 of fix-egress-denial-channel.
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

    /** Testing seam: the same source over boxes the caller supplies ({@link ContainerEnvironments} is final). */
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
            throw new CheckEnvironmentUnavailableException(
                    Unavailability.UNSERVABLE,
                    "a command check in a box" + " requires an attempt-commit workspace, got "
                            + workspace.getClass().getName());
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

    /**
     * The new denials of the verification box the chain holds, or none when it holds none (design
     * D14 of fix-egress-denial-channel): each built-in check's try reads it once, and the box's read
     * answers only what it recorded since its previous read, so the checks of one chain — which run
     * one after the other on the engine's thread — each get their own.
     */
    @Override
    public List<Denial> heldBoxDenials() {
        HeldBox current = held.get();
        return current == null
                ? List.of()
                : TryDenials.of(current.environment()).read();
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

    /** Materializes and seals {@code fresh}; each failure is typed apart (D13 of add-decision-arbiter). */
    private TaskExecutionEnvironment materialized(TaskExecutionEnvironment fresh, String attemptCommit) {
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
        // A run-ending refusal — the runtime's too little free space among them — is the run's, never
        // this box's unavailability (D17 as amended; D3 of add-subscription-limit-gate).
        return e instanceof RunEndingRefusal refused ? refused : unavailable(unavailability, e);
    }

    private static CheckEnvironmentUnavailableException unavailable(Unavailability unavailability, Exception e) {
        return new CheckEnvironmentUnavailableException(unavailability, "check box could not be materialized: " + e, e);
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
