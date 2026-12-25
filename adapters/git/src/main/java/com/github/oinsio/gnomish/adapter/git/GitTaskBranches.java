package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.BranchAdoption;
import com.github.oinsio.gnomish.app.port.git.BranchLocation;
import com.github.oinsio.gnomish.app.port.git.BranchLocationUnavailableException;
import com.github.oinsio.gnomish.app.port.git.BranchStateResult;
import com.github.oinsio.gnomish.app.port.git.BranchUndeliveredException;
import com.github.oinsio.gnomish.app.port.git.DeliveredRecord;
import com.github.oinsio.gnomish.app.port.git.ParkDeliveryVerdict;
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit;
import com.github.oinsio.gnomish.app.port.git.TaskListRow;
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource;
import com.github.oinsio.gnomish.domain.branch.BranchShape;
import com.github.oinsio.gnomish.domain.branch.BranchShapeClassifier;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import java.util.List;

/**
 * The git-subprocess implementation of {@link TaskBranchGit} (FR12b, design D12 of
 * split-into-modules): a thin facade over this package's existing single-purpose collaborators,
 * all sharing one {@link GitProcessRunner} so a slot's repo-level mutating commands serialize
 * against the same clone (design D8 of add-git-workflow — see {@link GitProcessRunner}'s class
 * javadoc for why sharing the runner matters).
 *
 * <p>Holds no logic of its own: every method delegates verbatim to the collaborator that already
 * implemented it, so this class exists purely to give the {@code application} layer one bound
 * capability seam instead of a dozen construction sites.
 *
 * <p>Implements FR2, FR9, FR10, FR13 of add-git-workflow; FR12b of split-into-modules; FR1,
 * FR2 of harden-task-branch-contract; FR11 of fix-terminal-receipt-convergence; FR6 of
 * own-git-invocation-policy; FR9, FR15 of fix-torn-pair-read.
 */
public final class GitTaskBranches implements TaskBranchGit {

    private final GitRunner runner;
    private final FactoryCloneRefFormat refFormat;
    private final ContainerResumeBranch resumeBranch;
    private final TaskBranchLocator locator;
    private final TaskBranchAdoption adoption;
    private final TaskBranchLister lister;
    private final BranchStateReader stateReader;
    private final DeliveredBranchReader deliveredReader;
    private final BestEffortClosingPush push;
    private final TaskBranchReconciliation reconciliation;
    private final ParkDeliveryFence parkFence;
    private final BranchTipFactsReader facts;
    private final BranchShapeClassifier classifier;

    /**
     * Package-private: outside this package the writer is built only by {@link
     * GitTaskBackend#taskGit}, over the one tenure record its bundle carries (F74 of
     * tighten-spec-contract), so no assembly can hand the writers a second book.
     *
     * @param runner the git subprocess runner shared across this facade's collaborators; never null
     * @param epochs the tenure whose epoch a container resume branch is stamped with; {@link
     *     ClaimEpochSource#NONE} where no claim is held — spelled out rather than defaulted, so a
     *     claimless assembly is a written choice (fix-claim-epoch-fence FR4)
     * @param retry the infrastructure budget every branch lookup is re-attempted under — the
     *     composition root's, so no collaborator builds its own (FR18 of
     *     supervise-daemon-loops-and-embed-dashboard); never null
     */
    GitTaskBranches(GitRunner runner, ClaimEpochSource epochs, GitInfrastructureRetry retry) {
        this.refFormat = new FactoryCloneRefFormat(runner);
        this.resumeBranch = new ContainerResumeBranch(runner, epochs, retry);
        this.locator = new TaskBranchLocator(runner, retry);
        this.adoption = new TaskBranchAdoption(runner, locator);
        this.lister = new TaskBranchLister(runner);
        this.stateReader = new BranchStateReader(runner, retry);
        this.deliveredReader = new DeliveredBranchReader(runner, retry);
        this.push = new BestEffortClosingPush(runner);
        this.reconciliation = new TaskBranchReconciliation(runner);
        this.parkFence = new ParkDeliveryFence(runner);
        this.facts = new BranchTipFactsReader();
        this.classifier = new BranchShapeClassifier();
        this.runner = runner;
    }

    @Override
    public void requireRefFormat(Path cloneDir) {
        // The ref-backend precondition only (design D13 of tighten-spec-contract, as amended
        // 2026-10-13): the factory writes no repository configuration (FR6, design D4 of
        // own-git-invocation-policy), so nothing follows the check here.
        refFormat.require(cloneDir);
    }

    @Override
    public BranchAdoption ensureLocalTaskBranch(Path cloneDir, String taskId) {
        return resumeBranch.ensureLocalBranch(cloneDir, taskId);
    }

    @Override
    public BranchAdoption adopt(Path cloneDir, String taskId, BranchLocation location) {
        return adoption.adopt(cloneDir, taskId, location);
    }

    @Override
    public BranchLocation locate(Path cloneDir, String taskId) {
        return locator.locate(cloneDir, taskId);
    }

    @Override
    public BranchShape classifyShape(Path cloneDir, String taskId) {
        // The read over this facade's own lookup, so a location has one parse (design D13 of
        // fix-terminal-receipt-convergence, as amended for task 6.6; crash-consistency item 14).
        return classifyShape(cloneDir, taskId, locator.locate(cloneDir, taskId));
    }

    @Override
    public BranchShape classifyShape(Path cloneDir, String taskId, BranchLocation location) {
        // No worktree is created (design D3). The envelope is read at the task's registered commit,
        // and the tip gives only its relation to it (design D13 of tighten-spec-contract). A branch
        // that lives only at origin is read at the pair its location carries, never through a
        // tracking ref, which another fetch may have moved (design D8 of fix-torn-pair-read).
        return switch (location) {
            case BranchLocation.Local(String ref) -> shapeOf(RefTipSource.at(runner, cloneDir, taskId, ref));
            case BranchLocation.RemoteTracking(BranchLocation.OriginRead.Observed seen) ->
                shapeOf(RefTipSource.observed(runner, cloneDir, taskId, seen));
            // A tracking ref the touchpoint fetch did not refresh decides nothing (design D24 of
            // harden-verification-integrity): every caller of this read routes, quarantines or
            // cleans on the shape, so a stale copy is refused as an unestablished location — a take
            // returns its claim, and no Bare copy is routed fresh nor an Unregistered one parked.
            case BranchLocation.RemoteTracking(BranchLocation.OriginRead.Unobserved(String _, UntrustedText why)) ->
                throw new BranchLocationUnavailableException(taskId, why);
            // Origin carries the branch and the fetch did not deliver it, with a copy in the clone or
            // without one: no outage of origin, so a claimed take counts the attempt (design D13 of
            // fix-torn-pair-read).
            case BranchLocation.RemoteTracking(BranchLocation.OriginRead.Undelivered(String _, UntrustedText why)) ->
                throw new BranchUndeliveredException(taskId, why);
            case BranchLocation.NotFound() -> new BranchShape.Bare();
            case BranchLocation.Unavailable(UntrustedText reason) ->
                throw new BranchLocationUnavailableException(taskId, reason);
            case BranchLocation.Undelivered(UntrustedText reason) ->
                throw new BranchUndeliveredException(taskId, reason);
            // A branch git's validation refused is content this clone cannot read — the quarantine
            // shape, so the take parks the task for a human on this first classification and spends
            // no attempt: the next fetch reads the same objects (FR5 of own-git-transfer-argv). The
            // report leaves its carrier through the log exit here, where it becomes the shape's
            // diagnosis phrase.
            case BranchLocation.Refused(UntrustedText report) -> new BranchShape.Corrupt(report.forLog());
        };
    }

    private BranchShape shapeOf(BranchTipSource source) {
        return classifier.classify(facts.read(source));
    }

    @Override
    public List<TaskListRow> list(Path cloneDir) {
        return lister.list(cloneDir);
    }

    @Override
    public BranchStateResult readState(Path cloneDir, String taskId) {
        return stateReader.read(cloneDir, taskId);
    }

    @Override
    public DeliveredRecord readDelivered(Path cloneDir, String taskId) {
        return deliveredReader.read(cloneDir, taskId);
    }

    @Override
    public void pushClosingBestEffort(Path worktreeRoot, String taskId) {
        push.pushBestEffort(worktreeRoot, taskId);
    }

    @Override
    public void reconcileRemote(Path cloneDir, String taskId, String touchpoint) {
        reconciliation.reconcile(cloneDir, taskId, touchpoint);
    }

    @Override
    public ParkDeliveryVerdict fenceParkDelivery(Path cloneDir, String taskId) {
        return parkFence.ensureDelivered(cloneDir, taskId);
    }
}
