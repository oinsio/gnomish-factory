package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.pipeline.BoundTaskTier;
import com.github.oinsio.gnomish.app.port.tracker.ParkReason;
import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.app.port.tracker.Tracker;
import com.github.oinsio.gnomish.app.take.BaseLawReport;
import com.github.oinsio.gnomish.app.take.TakeResult;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.pipeline.ConfigError;
import com.github.oinsio.gnomish.domain.pipeline.LoadOutcome;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The per-task law read of a fresh claim (FR13, UX5, design D14 of add-base-ref-resolution): the
 * task tier of the definition is read from the law binding the task runs under, and it — never the
 * startup definition — is what the task is synthesized from, created with, and run under. The one
 * step both ends of the fresh-claim pair ({@link TakeFreshClaim}, {@link TakeContainerFreshClaim})
 * share, so the rule lives once.
 *
 * <p><b>A base that fails to load parks its task.</b> The failure is deterministic — re-reading the
 * same commit yields the same errors — so it is neither an infrastructure failure in the
 * crash-consistency sense (no claim release into a retry loop) nor a quality failure (no stage
 * attempt burned): the task parks as {@link ParkReason#INFRA} — a pipeline problem that needs a
 * human fix followed by a bare retry, exactly the {@code CannotVerify}/{@code CannotExecute}/
 * {@code PipelineMismatch} shape {@link TakeEscalationExit} already parks that way — never {@link
 * ParkReason#ESCALATION}, which promises a decision reply this park neither expects nor consumes.
 * The report names the resolved base ref (the pin's name, never the commit), the law commit on its
 * own line, and every located error, exactly the shape a
 * startup load failure prints. The park is best-effort in the shape of
 * {@link com.github.oinsio.gnomish.app.take.TakeQuarantinePark}: a tracker that cannot be written
 * must not turn a classified stop into an escaping exception, and the report travels back in the
 * result either way. No abort marker is written, so the task's abort facts, backoff and fuse stay
 * as they were.
 *
 * <p>Only the task tier is read: the trusted tier was bound at startup and the assembly exposes no
 * read of it (D15).
 *
 * <p>Implements FR13, UX5 of add-base-ref-resolution.
 */
final class TaskTierLaw {

    private static final Logger log = LoggerFactory.getLogger(TaskTierLaw.class);

    private TaskTierLaw() {}

    /** What the read decided: the task's own definition, or the park that ends the claim. */
    sealed interface Outcome permits Bound, Parked {}

    /**
     * The task tier loaded cleanly.
     *
     * @param definition the definition this task runs under
     * @param repositoryRoot the repository the law was read from — the clone whose objects hold
     *     {@code lawCommit}
     * @param lawCommit the peeled law commit, kept typed (design D12, revised 2026-09-10): it is
     *     both the revision the run re-opens its law at and the start point the task branch is cut
     *     from, so law, branch and pin name one SHA by construction. Downgrading it to hex and
     *     re-resolving that string is what let a stale local ref win the start point.
     */
    record Bound(PipelineDefinition definition, Path repositoryRoot, ObjectId lawCommit) implements Outcome {

        /**
         * The binding this task's run assembles its law under — the commit itself, so re-opening
         * the law resolves nothing.
         *
         * @return the commit binding; never null
         */
        LawBinding lawBinding() {
            return LawBinding.atCommit(repositoryRoot, lawCommit);
        }
    }

    /**
     * The base's definition failed to load and the task was parked.
     *
     * @param result the terminal result carrying the report
     */
    record Parked(TakeResult result) implements Outcome {}

    /**
     * Reads the task tier at {@code binding} and either binds the task to it or parks the task.
     *
     * @param assembly the run assembly carrying the invocation's pipeline source; never null
     * @param base the task's resolved and refreshed base: its law binding (which repository and
     *     commit the law is read from) and the resolved ref name a park report names; never null
     * @param order the take order of the claimed task, still carrying the startup definition —
     *     whose first stage names the last structurally-known position a parked task reports, a
     *     park here never entered a stage — and the tracker for the best-effort park; never null
     * @return the bound definition, or the park result; never null
     * @throws UncheckedIOException if the law cannot be read at all — an I/O fault, which the
     *     caller's crash arm classifies, never a validation problem
     */
    static Outcome bind(RunAssembly assembly, FreshClaimBaseBinding.Bound base, TakeOrder order) {
        LawBinding binding = base.lawBinding();
        BoundTaskTier taskTier;
        try {
            taskTier = assembly.bindTaskTier(binding);
        } catch (IOException unreadable) {
            throw new UncheckedIOException("cannot read the pipeline law at " + revisionOf(binding), unreadable);
        }
        return switch (taskTier.outcome()) {
            case LoadOutcome.Loaded(var definition) ->
                new Bound(definition, binding.repositoryRoot(), taskTier.lawCommit());
            case LoadOutcome.Invalid(List<ConfigError> errors) ->
                new Parked(park(baseRefOf(base), taskTier.lawCommit(), errors, order));
        };
    }

    private static TakeResult park(String baseRef, ObjectId lawCommit, List<ConfigError> errors, TakeOrder order) {
        TaskRef ref = order.ref();
        String report = BaseLawReport.of(order.taskId(), baseRef, lawCommit, errors);
        log.error(
                OperatorEvent.TASK_BASE_LAW_INVALID.head()
                        + "parking task {}: the pipeline definition at base {} (law commit {}) fails to load with {}"
                        + " located error(s)",
                ref.id(),
                baseRef,
                lawCommit.hex(),
                errors.size());
        parkBestEffort(order.tracker(), ref, report);
        TaskState finalState = TaskState.atStart(order.run().definition());
        return new TakeResult.AwaitingHuman(finalState, ParkReason.INFRA, report);
    }

    /**
     * Parks a claimed task whose law could not be described (design D5 of define-executor-contract,
     * as revised 2026-10-31; ADR 0019, decision 5): the same park an invalid base law takes — {@link
     * ParkReason#INFRA}, best-effort, no abort marker, no attempt burned, no daemon condition — with
     * a report naming the law and every located error. Called after the task branch exists, so the
     * state the task stands at is the caller's.
     *
     * <p>Implements FR4, FR13, UX1 of define-executor-contract.
     *
     * @param binding the law the run was to be frozen from; never null
     * @param errors the preflight's located errors; never empty
     * @param order the take order of the claimed task; never null
     * @param state the state the task stands at; never null
     * @return the parked result; never null
     */
    static TakeResult parkUndescribed(LawBinding binding, List<ConfigError> errors, TakeOrder order, TaskState state) {
        TaskRef ref = order.ref();
        String law = revisionOf(binding);
        log.error(
                OperatorEvent.TASK_LAW_UNDESCRIBED.head()
                        + "parking task {}: the pipeline law at {} failed its describe preflight with {} located"
                        + " error(s)",
                ref.id(),
                law,
                errors.size());
        String report = BaseLawReport.undescribed(order.taskId(), law, errors);
        parkBestEffort(order.tracker(), ref, report);
        return new TakeResult.AwaitingHuman(state, ParkReason.INFRA, report);
    }

    private static void parkBestEffort(Tracker tracker, TaskRef ref, String report) {
        try {
            tracker.park(ref, ParkReason.INFRA, report);
        } catch (RuntimeException unparked) {
            log.error(
                    OperatorEvent.BASE_LAW_PARK_FAILED.head()
                            + "park(INFRA) failed for task {} whose base law is invalid; stopping for a human"
                            + " anyway",
                    ref.id(),
                    unparked);
        }
    }

    /**
     * The resolved base ref a park report names (F99 of tighten-spec-contract): the pin's ref, the
     * one place the resolved name is held — the law binding carries only the refreshed commit, so
     * naming the base from it would print the SHA twice. A fresh claim's pin is always built from
     * the resolver's decision, so its ref is never absent here.
     */
    private static String baseRefOf(FreshClaimBaseBinding.Bound base) {
        return Objects.requireNonNull(base.pin().ref(), "a fresh claim's base pin always names its ref");
    }

    /** What an I/O fault names: the revision or ref a binding was stated with, or the tree it reads. */
    private static String revisionOf(LawBinding binding) {
        return switch (binding) {
            case LawBinding.AtRevision atRevision -> atRevision.revision();
            case LawBinding.AtRef atRef -> atRef.refName();
            case LawBinding.AtCommit atCommit -> atCommit.commit().hex();
            case LawBinding.WorkingTree workingTree -> "working tree at " + workingTree.repositoryRoot();
        };
    }
}
