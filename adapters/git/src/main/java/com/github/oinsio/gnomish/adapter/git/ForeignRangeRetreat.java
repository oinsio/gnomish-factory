package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.FactoryRegisterRead.RegisterReading;
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource;
import com.github.oinsio.gnomish.domain.branch.BranchShape;
import com.github.oinsio.gnomish.domain.branch.BranchShapeClassifier;
import com.github.oinsio.gnomish.domain.branch.TipRelation;
import java.nio.file.Path;

/**
 * The replica reconciler's one arm for a foreign range (design D28 rule 3 of
 * harden-verification-integrity): whether a factory clone whose line is ahead of origin as observed
 * holds a range only an adoption of origin's line could have put there, and that origin no longer
 * holds — so the reconciler discards it to origin's tip, as it discards a diverged line. The clone
 * keeps a foreign range only while origin does.
 *
 * <p>All of these hold, or nothing moves:
 *
 * <ul>
 *   <li>the reconciler is the factory clone's: a host worktree's range may be the operator's own
 *       unpushed commits, and there the gate after the reconcile parks the task instead;
 *   <li>this instance holds a tenure on the task: the claimless paths ({@code run --resume}) never
 *       give up a line no lease arbitrated, as a diverged line is not given up there either;
 *   <li>origin's tip stands at or above the clone's register, so origin's line still carries the
 *       factory's record and the move gives up nothing the register named;
 *   <li>the pair classifies as {@link BranchShape.ForeignRange} through the classifier every reader
 *       of the shape uses, over the one reading the move's compare-and-swap then names.
 * </ul>
 *
 * <p>The decision only: the move is {@link FactoryRegister#adopt}, called by the reconciler, one
 * ref transaction whose compare-and-swap names the reading — so a kill before it leaves the pair as
 * it was (the next pickup decides again), and a kill after it leaves the branch at origin's tip with
 * nothing above the register, which a second pass reads as equal and leaves alone.
 *
 * <p>Implements FR23 of harden-verification-integrity.
 */
final class ForeignRangeRetreat {

    private final GitRunner runner;
    private final Path repo;
    private final ClaimEpochSource epochs;
    private final boolean factoryClone;
    private final BranchTipFactsReader facts = new BranchTipFactsReader();
    private final BranchShapeClassifier classifier = new BranchShapeClassifier();

    /**
     * @param runner the git subprocess seam the reconciler holds
     * @param repo the clone, or a worktree of it, the reconciler acts in
     * @param epochs the tenure this instance holds; {@link ClaimEpochSource#NONE} on a claimless path
     * @param factoryClone whether the reconciler is the factory clone's ({@code forClone}); a host
     *     worktree's never retreats
     */
    ForeignRangeRetreat(GitRunner runner, Path repo, ClaimEpochSource epochs, boolean factoryClone) {
        this.runner = runner;
        this.repo = repo;
        this.epochs = epochs;
        this.factoryClone = factoryClone;
    }

    /**
     * Whether the clone's line, ahead of origin's observed tip, is a foreign range to give up.
     *
     * @param taskId the task the pair belongs to
     * @param local the clone's pair, one reading
     * @param origin origin's pair as the touchpoint fetch observed it; its tip an ancestor of the
     *     clone's
     * @return {@code true} when the reconciler discards the local line to origin's tip
     */
    boolean leavesClone(String taskId, RegisterReading local, OriginObservation.Observed origin) {
        if (!factoryClone || !(local.relation() instanceof TipRelation.AboveRegister above)) {
            return false;
        }
        if (epochs.epochFor(taskId).isEmpty() || !isAncestor(above.register(), origin.tip())) {
            return false;
        }
        return classifier.classify(facts.read(RefTipSource.of(runner, repo, local)))
                instanceof BranchShape.ForeignRange;
    }

    // GitReadGate.answered: an interrupted merge-base would otherwise answer for a pair it never
    // compared.
    private boolean isAncestor(String ancestor, String descendant) {
        return GitReadGate.answered(
                                ancestor,
                                "merge-base",
                                runner.run(repo, "merge-base", "--is-ancestor", ancestor, descendant))
                        .exitCode()
                == 0;
    }
}
