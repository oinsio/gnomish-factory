package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.TaskRepository;
import com.github.oinsio.gnomish.app.port.git.BasePin;
import com.github.oinsio.gnomish.app.port.git.BranchAdoption;
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException;
import com.github.oinsio.gnomish.app.port.git.LocalTaskBranch;
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit;
import com.github.oinsio.gnomish.baseref.AllowedBases;
import com.github.oinsio.gnomish.baseref.BaseDecision;
import com.github.oinsio.gnomish.baseref.BaseDesignator;
import com.github.oinsio.gnomish.baseref.BaseRefRequest;
import com.github.oinsio.gnomish.baseref.BaseRefResolver;
import com.github.oinsio.gnomish.baseref.BaseResolution;
import com.github.oinsio.gnomish.baseref.ResolutionMode;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * The task-creation helper {@link GitModeRunner} needs on the fresh-run path — split out purely to
 * keep {@link GitModeRunner} within the project's file-size guidance
 * (`.claude/rules/process-invariants.md`); the behavior is unchanged from what {@link
 * GitModeRunner} used to do inline. The state/task readbacks that used to live here moved onto the
 * {@link com.github.oinsio.gnomish.app.port.git.TaskStoreGit} port (FR12b, design D12 of
 * split-into-modules): they parsed the git adapter's own file layout, which no {@code application}
 * class may know.
 *
 * <p>Implements FR6, FR7 of add-git-workflow; FR4, FR10 of add-base-ref-resolution; FR8 of
 * fix-terminal-receipt-convergence; FR12 of fix-torn-pair-read.
 */
final class GitFreshTaskSupport {

    private GitFreshTaskSupport() {}

    /**
     * Delegates to {@link TaskRepository#createTask} — the sole branch/worktree creator on the
     * fresh-run path — remapping its {@link GitTaskRepositoryException} to a {@link
     * UsageException} (exit code 2): on a fresh run, an already-existing branch for this taskId and a
     * start commit this clone does not hold name an operator mistake, not a resumable condition.
     *
     * <p>The same type also carries a step that failed, such as a {@code git branch} git refused. So
     * the message ties each piece of advice to the reason it answers, and says that another task id
     * or base does not help with any other reason (FR12 of fix-torn-pair-read). A ref store git could
     * not read is another type, and it leaves this method as it is.
     *
     * <p><b>The branch starts at the caller's law commit</b> (FR15, design D12 of
     * add-base-ref-resolution, revised 2026-09-10): the commit its law was peeled at, handed on as
     * a typed value so no name reaches the repository port to be resolved a second time. The pin
     * travels beside it as metadata only.
     *
     * <p>{@code pin} is built by the caller: a manual-run caller resolves one first through {@link
     * #resolveManualBase}, while a take/serve caller that already ran {@code FreshClaimBaseBinding}
     * passes the pin that binding recorded — this method never re-resolves a ref it is handed,
     * which matters because a second MANUAL-mode resolve of an already-resolved ref would report it
     * back under {@link com.github.oinsio.gnomish.baseref.BaseRule#EXPLICIT_ARGUMENT} regardless of
     * the tier that actually produced it (FR7 of add-base-ref-resolution: the pin records the REAL
     * rule, not an artifact of how this method is called).
     *
     * <p>{@code initialState} is the state the caller synthesized from the frozen pipeline law,
     * recorded in the STARTED commit beside the context (FR3, design D2 of
     * harden-task-branch-contract) so a first-round crash still leaves a readable branch.
     */
    static void createTask(
            TaskRepository taskRepository,
            String taskId,
            TaskContext context,
            ObjectId lawCommit,
            BasePin pin,
            TaskState initialState) {
        try {
            taskRepository.createTask(context, lawCommit, pin, initialState);
        } catch (GitTaskRepositoryException e) {
            // The fold re-mints (design D5 of type-untrusted-text): the message being quoted may
            // itself quote what git said, so it reaches this message through the carrier's log
            // exit rather than as the raw String the lower exception happens to hold. The detail
            // is already inert when the lower arm took a carrier, so the re-mint costs nothing
            // and keeps the provenance — the shape GithubTransportException uses for its fold.
            throw new UsageException("could not start git-mode task \"" + taskId + "\": "
                    + UntrustedText.subprocess(String.valueOf(e.getMessage()))
                    + ". This is a fresh run, not --resume."
                    + " If the branch already exists, pick a different --task-id or resume the existing task."
                    + " If the base commit is not in this clone, fix --base."
                    + " For any other reason another --task-id or --base does not help: repair what the reason names.");
        }
    }

    /**
     * The fresh task's local branch, as the adoption owner answers it right after {@link
     * #createTask} made the head (design D10 of fix-terminal-receipt-convergence): the lookup finds
     * the head local — one ref read, no fetch — and the owner answers it already local, so a fresh
     * claim hands its writers' entries the same typed value a resume does, taken from the owner and
     * never built here.
     *
     * @param branches the task-branch port the lookup and the adoption are asked of; never null
     * @param cloneDir the clone the branch was just created in; never null
     * @param taskId the tracker's original taskId; never blank
     * @return the branch, already local
     * @throws IllegalStateException if the owner finds no branch the creation just made
     */
    static LocalTaskBranch createdBranch(TaskBranchGit branches, Path cloneDir, String taskId) {
        return switch (branches.adopt(cloneDir, taskId, branches.locate(cloneDir, taskId))) {
            case LocalTaskBranch local -> local;
            case BranchAdoption.Nowhere() ->
                throw new IllegalStateException(
                        "the branch of fresh task \"" + taskId + "\" is not in this clone right after its creation");
        };
    }

    /**
     * Resolves a manual-run {@code --base} argument (or its absence) to a {@link BaseDecision}
     * through {@link BaseRefResolver} rather than a hand-rolled default: an absent designator and
     * no allowed-base tier apply at this call site (the caller has no tracker task and no
     * trusted-tier config in hand — that richer input is {@code FreshClaimBaseBinding}'s job for
     * the take/serve paths), and {@link ResolutionMode#MANUAL} guarantees resolution always answers
     * {@link BaseResolution.Resolved}: an explicit {@code --base} wins outright, otherwise it falls
     * through to {@link BaseRefResolver#LOCAL_HEAD_REF}, the clone's current {@code HEAD} —
     * reproducing the previous ad-hoc default exactly, now through the one real policy component
     * instead of a duplicated literal.
     */
    static BaseDecision resolveManualBase(@Nullable String base) {
        BaseRefRequest request = new BaseRefRequest(
                base, BaseDesignator.absent(), AllowedBases.empty(), null, ResolutionMode.MANUAL, null);
        return requireResolved(BaseRefResolver.resolve(request), GitFreshTaskSupport::unreachableOnManualPath);
    }

    /**
     * Builds the exception for the one arm {@link #resolveManualBase} can never actually take: at
     * this call site resolution is structurally always {@link BaseResolution.Resolved} (an absent
     * designator abstains, there is no configured default, and {@link ResolutionMode#MANUAL}
     * guarantees the {@link BaseRefResolver#LOCAL_HEAD_REF} fallback). Named and package-private
     * rather than inlined as a lambda in {@link #resolveManualBase} so a spec can invoke this exact
     * method directly with a hand-built {@link BaseResolution.Underdetermined} — an inline lambda
     * here would itself be dead code no test could reach, the same coverage trap one layer up.
     */
    static RuntimeException unreachableOnManualPath(BaseResolution.Underdetermined underdetermined) {
        return new IllegalStateException(
                "base ref resolution was underdetermined on a manual fresh-run path, which should never happen: "
                        + underdetermined.reason());
    }

    /**
     * Maps any {@link BaseResolution} to its resolved {@link BaseDecision}, or throws the exception
     * {@code onUnderdetermined} builds from the refusal. Extracted so both branches are
     * independently testable: at this call site resolution is structurally always {@link
     * BaseResolution.Resolved}, so the {@link BaseResolution.Underdetermined} arm is unreachable
     * from {@link #resolveManualBase} itself — a unit spec exercises it directly with a hand-built
     * value instead.
     */
    static BaseDecision requireResolved(
            BaseResolution resolution, Function<BaseResolution.Underdetermined, RuntimeException> onUnderdetermined) {
        return switch (resolution) {
            case BaseResolution.Resolved resolved -> resolved.decision();
            case BaseResolution.Underdetermined underdetermined -> throw onUnderdetermined.apply(underdetermined);
        };
    }
}
