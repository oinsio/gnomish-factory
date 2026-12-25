package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer;
import com.github.oinsio.gnomish.gittransfer.GitPush;
import com.github.oinsio.gnomish.gittransfer.RegisterRef;
import com.github.oinsio.gnomish.subprocess.Termination;
import java.nio.file.Path;

/**
 * The closing push (design D13 of tighten-spec-contract): the one way a factory closing commit —
 * STARTED, a round's state commit, an outcome, an approval, a decision, a salvage, the cleanup, the
 * tracker-write receipt — or a catch-up of one reaches {@code origin}: {@code git push --atomic} of
 * the branch and the register, built by the transfer owner ({@link GitPush#closing}), so origin's
 * two refs land together or not at all, one durable step. The clone's two refs were already moved
 * together by the closing commit's own ref transaction ({@link FactoryRegister#close}), so a push
 * never needs to register anything first.
 *
 * <p>It is every push of a task (design D25 of harden-verification-integrity): the mid-round pushes
 * of both media ({@link BestEffortPush} from {@link MidRoundPushListener}, {@link
 * HarvestAdmission#pushAdmitted}) send the same pair, the register unmoved at the closing commit it
 * already names, so origin's register is never behind a closing commit origin's branch contains.
 * Both refspecs are unforced: a register that is not a fast-forward of origin's is refused, and
 * {@code --atomic} then moves neither ref.
 *
 * <p>It sends two commit ids, those of one reading of the pair ({@link FactoryRegisterRead}), and
 * never two ref names (design D3 of fix-torn-pair-read): git would resolve the names one after the
 * other, and a ref transaction between them would give origin a pair the clone never held. How the
 * tip stands relative to the register is not asked, because a push does not need it. A pair
 * that could not be read, and a clone with no register, are a failed result that sent nothing.
 *
 * <p>Pure primitive: no retry, no logging of the push's outcome — the raw result goes back to the
 * caller, which owns what a failure means (one WARN for the best-effort points, a bounded
 * re-attempt for the load-bearing first push and the verifying fences).
 *
 * <p>Implements FR13, NFR-S2 of tighten-spec-contract; FR21 of harden-verification-integrity;
 * FR4, NFR-S1 of fix-torn-pair-read.
 */
// Not a record: a behavior-bearing command seam, like its siblings in this package.
@SuppressWarnings("ClassCanBeRecord")
final class ClosingPush {

    /** The exit code of a push that was not sent. Git answers the same for a source ref it lacks. */
    private static final int NOT_SENT = 1;

    private final GitRunner runner;
    private final FactoryRegisterRead pair;

    ClosingPush(GitRunner runner) {
        this.runner = runner;
        this.pair = new FactoryRegisterRead(runner);
    }

    /**
     * Pushes the task branch and its register to {@code origin}, atomically, as one reading of the
     * pair found them.
     *
     * @param repo the clone, or a worktree of it; never null
     * @param taskId the tracker's original taskId; never blank
     * @return the raw command result — a non-zero exit code is a normal outcome here. When nothing
     *     was sent it is a failed result whose stderr says why. Its termination is that of the read
     *     that did not answer, so an interrupted read is not taken for a push origin refused
     */
    GitCommandResult push(Path repo, String taskId) {
        return switch (pair.idsAt(repo, taskId, TaskBranchRefs.head(taskId))) {
            case PairAnswer.Read read -> send(repo, taskId, read.pair());
            case PairAnswer.Unread unread ->
                notSent(String.valueOf(unread.refusal().getMessage()), unread.termination());
        };
    }

    private GitCommandResult send(Path repo, String taskId, ShownPair ids) {
        RegisterRef register = FactoryRegisterRefs.of(taskId);
        if (ids.register().isEmpty()) {
            return notSent(
                    "the clone holds no register " + register.name() + ", so nothing was sent to origin",
                    Termination.EXITED);
        }
        return runner.run(
                repo,
                GitPush.closing(
                        new GitPush.Branch(TaskIdSanitizer.branchName(taskId), ids.tip()),
                        new GitPush.Register(register, ids.register().get())));
    }

    private static GitCommandResult notSent(String why, Termination termination) {
        return GitCommandResult.of(NOT_SENT, "", why, termination);
    }
}
