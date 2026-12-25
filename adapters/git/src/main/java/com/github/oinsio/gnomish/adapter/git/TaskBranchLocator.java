package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer;
import com.github.oinsio.gnomish.app.port.git.BranchLocation;
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException;
import com.github.oinsio.gnomish.app.port.git.InvalidTaskIdException;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Locates the task branch {@code gnomish/<taskId>} in a clone: a local branch, else the touchpoint
 * fetch of exactly that one ref (and the task's register) from {@code origin}, with a
 * remote-tracking ref already present as the fallback when origin cannot deliver (design D13 of
 * tighten-spec-contract, amended 2026-10-13: {@code git clone} brings a tracking ref without its
 * register, so a present tracking ref no longer ends the search). Shared verbatim by two very different callers: resume
 * (task 4.6), which goes on to materialize a worktree from whatever ref this returns, and
 * inspection (`status`/`usage`, task 5.2), which only ever reads via {@code git show <ref>:<path>}
 * and must never create a local branch or touch the working copy itself — this locator never
 * checks out anything, so both callers get the same read-only guarantee for free.
 *
 * <p>The narrow fetch uses {@code git fetch origin +<branch>:refs/remotes/origin/<branch>} — an
 * explicit source:destination refspec naming exactly one branch, never {@code --all} or a
 * wildcard, forced so a stale tracking ref of an origin branch rewritten since is replaced rather
 * than refused (design D24 of harden-verification-integrity, as amended 2026-12-03) — which both retrieves the one ref needed and leaves a proper {@code
 * refs/remotes/origin/...} tracking ref behind, verified empirically to be readable by both {@code
 * git show} and usable as a {@code git worktree add} start point. Its argv is the transfer
 * owner's ({@code GitTransfer.reportingFetch} in {@code :gittransfer}, ADR 0008), the one construction site
 * of every factory transfer, so "exactly one ref" is enforced by the flags as well as by the
 * refspec: without them git auto-follows tags into the operator's own {@code refs/tags/} and
 * truncates {@code FETCH_HEAD}, two writes this clone was promised it would never see. This
 * satisfies FR8's "never fetching anything else" — the one other ref the same transfer names is the
 * task's own factory register ({@link TouchpointFetch}, design D13 of tighten-spec-contract), which
 * lands in the clone's register beside the tracking ref.
 *
 * <p>A fetch that did not deliver is put to {@link UndeliveredFetchClassifier}, whose answer is the
 * location. The answers another attempt may change, {@link BranchLocation.Unavailable} and the two
 * {@code Undelivered} members, are retried under {@link GitInfrastructureRetry} and, if they never
 * settle, left for the caller to stop on.
 *
 * <p>A ref of the clone itself that could not be read is no answer of this class. The refusal of {@link
 * RefLookup} leaves {@link #locate} unchanged, because every reader takes {@link
 * BranchLocation.Unavailable} for an outage of origin, and origin was not the one that failed
 * (design D11 of fix-torn-pair-read).
 *
 * <p>A {@link BranchLocation.RemoteTracking} says whether the touchpoint fetch observed origin
 * (design D24 of harden-verification-integrity): the tip the fetch reported and the register
 * the location is read at when it did (design D4, D8 of fix-torn-pair-read), and why not when the
 * answer is a present ref the fetch did not refresh.
 *
 * <p>Implements FR8, FR13 of add-git-workflow; FR6 of harden-task-branch-contract; FR13 of
 * tighten-spec-contract; FR20 of harden-verification-integrity; FR5, FR9, FR12, FR14, FR15 of
 * fix-torn-pair-read.
 */
public final class TaskBranchLocator {

    private final RefLookup refs;
    private final GitInfrastructureRetry retry;
    private final TouchpointFetch touchpoint;
    private final FactoryRegisterRead clonePair;
    private final UndeliveredFetchClassifier undelivered;

    /**
     * @param runner the git subprocess seam; never null
     * @param retry the infrastructure budget the unsettled lookup is re-attempted under; never null
     */
    public TaskBranchLocator(GitRunner runner, GitInfrastructureRetry retry) {
        this.refs = new RefLookup(runner);
        this.retry = retry;
        this.touchpoint = new TouchpointFetch(runner);
        this.clonePair = new FactoryRegisterRead(runner);
        this.undelivered = new UndeliveredFetchClassifier(runner);
    }

    /**
     * Locates the task branch for {@code taskId} in the clone at {@code cloneDir}.
     *
     * @param cloneDir the working directory of an existing git clone (the {@code --dir} target)
     * @param taskId the tracker's original taskId; sanitized via {@link
     *     TaskIdSanitizer#branchName}
     * @return where the branch was found — local, remote-tracking (already present or
     *     just-fetched), confirmed missing everywhere, unestablished because origin could not be
     *     asked, carried by origin and not delivered, or refused by object validation
     * @throws InvalidTaskIdException if {@code taskId} cannot be sanitized into a safe branch name
     * @throws BranchTipUnavailableException if the clone could not read a ref of its own; the first
     *     such refusal ends the lookup, with no further attempt
     */
    public BranchLocation locate(Path cloneDir, String taskId) {
        String branchName = TaskIdSanitizer.branchName(taskId);
        return retry.until(() -> lookUp(cloneDir, taskId, branchName), TaskBranchLocator::settled);
    }

    /**
     * Whether the answer needs no further attempt. An origin that did not answer may answer next time,
     * and a failed transfer may land.
     */
    private static boolean settled(BranchLocation located) {
        return switch (located) {
            case BranchLocation.Unavailable _,
                    BranchLocation.Undelivered _,
                    BranchLocation.RemoteTracking(BranchLocation.OriginRead.Undelivered _) -> false;
            case BranchLocation.Local _,
                    BranchLocation.NotFound _,
                    BranchLocation.Refused _,
                    BranchLocation.RemoteTracking(BranchLocation.OriginRead.Observed _),
                    BranchLocation.RemoteTracking(BranchLocation.OriginRead.Unobserved _) -> true;
        };
    }

    private BranchLocation lookUp(Path cloneDir, String taskId, String branchName) {
        String localRef = TaskBranchRefs.head(taskId);
        if (refs.present(cloneDir, localRef)) {
            return new BranchLocation.Local(localRef);
        }
        // A remote-tracking ref already present does not end the search (design D13 of
        // tighten-spec-contract, amended 2026-10-13): `git clone` and an operator's own fetch bring
        // the branch without its factory register, and the touchpoint fetch is the register's only
        // route into a clone with no local branch. No local branch exists here, so nothing local
        // can be ahead of origin's register: it lands in the clone's register itself.
        OriginObservation seen = touchpoint.fetch(cloneDir, taskId, branchName, TouchpointFetch.Landing.IN_PLACE);
        if (seen instanceof OriginObservation.Observed observed) {
            return observed(cloneDir, taskId, observed);
        }
        return undelivered.classify(cloneDir, taskId, ((OriginObservation.Unobserved) seen).fetch());
    }

    /**
     * The location observed at origin, with the register every reader and the adoption stand on
     * (design D8 of fix-torn-pair-read): origin's, or the clone's own when origin carried none. The
     * clone's is no copy with no date, because no plain fetch writes it.
     */
    private BranchLocation observed(Path cloneDir, String taskId, OriginObservation.Observed seen) {
        Optional<String> register =
                seen.register().or(() -> clonePair.registered(cloneDir, taskId).map(RegisteredCommit::id));
        return new BranchLocation.RemoteTracking(new BranchLocation.OriginRead.Observed(seen.tip(), register));
    }
}
