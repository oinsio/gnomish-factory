package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.RemoteBranchTip.Carriage;
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer;
import com.github.oinsio.gnomish.app.port.git.BranchLocation;
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException;
import com.github.oinsio.gnomish.subprocess.Termination;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Says what a touchpoint fetch that did not deliver the task branch means, as a member of {@link
 * BranchLocation}. {@link TaskBranchLocator} asks it once for each such fetch.
 *
 * <p>A fetch that does not produce the ref is <em>not</em> absence (FR6 of
 * harden-task-branch-contract): it is a question this clone cannot answer, and only {@code origin}
 * can. So origin is asked, by one {@code ls-remote} through {@link RemoteBranchTip}, and its
 * three-way answer is the classification. In a clone with no earlier copy of the branch, origin
 * answering that it holds no such ref is {@link BranchLocation.NotFound}. Origin never answering is
 * {@link BranchLocation.Unavailable}, on which a take releases its claim outside the abort
 * accounting. Origin holding the branch is {@link BranchLocation.Undelivered}, on which a take ends
 * as a counted crash. Treating every failed fetch as absence is what forked a duplicate branch for a
 * task that already had one.
 *
 * <p>The same question is asked when the clone holds an earlier tracking ref (design D13 of
 * fix-torn-pair-read). A fetch fails while origin answers when, for one, any ref of the clone names an
 * object the clone does not hold. That is no outage of origin, so it is answered {@link
 * BranchLocation.OriginRead.Undelivered}. Every other answer of origin leaves the copy unobserved.
 *
 * <p>Implements FR6 of harden-task-branch-contract; FR5 of own-git-transfer-argv; FR20 of
 * harden-verification-integrity; FR12, FR14, FR15 of fix-torn-pair-read.
 */
final class UndeliveredFetchClassifier {

    private static final Logger log = LoggerFactory.getLogger(UndeliveredFetchClassifier.class);

    private final RefLookup refs;
    private final OriginRemote origin;
    private final RemoteBranchTip remoteTip;

    /** @param runner the git subprocess seam; never null */
    UndeliveredFetchClassifier(GitRunner runner) {
        this.refs = new RefLookup(runner);
        this.origin = new OriginRemote(runner);
        this.remoteTip = new RemoteBranchTip(runner);
    }

    /**
     * What {@code fetch} means for the location of the task branch.
     *
     * @param cloneDir the clone the fetch ran in, which holds no local branch of the task
     * @param taskId the tracker's original taskId
     * @param fetch the touchpoint fetch that did not deliver the branch
     * @return refused by object validation, the clone's earlier copy, confirmed missing,
     *     unestablished, or carried by origin and not delivered
     * @throws BranchTipUnavailableException if the clone could not read its tracking ref
     */
    BranchLocation classify(Path cloneDir, String taskId, GitCommandResult fetch) {
        String branchName = TaskIdSanitizer.branchName(taskId);
        // Asked first, from the stderr alone (design D4 of own-git-transfer-argv): validation refused
        // what origin served, so the carriage is known and the refusal is the finding, a fact about the
        // branch's history that no retry changes. It is a task-level park, never the unavailable arm
        // (FR5), and never a fallback to an older copy.
        Optional<BranchLocation> refused = refused(branchName, fetch);
        if (refused.isPresent()) {
            return refused.get();
        }
        String trackingRef = TaskBranchRefs.tracking(taskId);
        if (refs.present(cloneDir, trackingRef)) {
            return heldCopy(cloneDir, taskId, branchName, trackingRef, fetch);
        }
        // No origin means no one to ask: whatever this clone holds is the whole truth, and a
        // purely local run must keep routing fresh rather than aborting forever (UX3). Only a
        // fetch that ran to its own exit may take that shortcut. The configuration read is a git
        // invocation too, and a shutdown or a deadline cuts it short exactly as it cut the fetch
        // short — "git remote get-url origin failed" is then indistinguishable from "this clone
        // has no origin", so believing it here would answer absence to a question nobody asked.
        // A fetch that never exited falls through to origin's answer instead, where a remote
        // that did not answer is reported as unestablished (FR6).
        if (fetch.termination() == Termination.EXITED && !origin.isConfigured(cloneDir)) {
            return new BranchLocation.NotFound();
        }
        return noCopy(cloneDir, taskId, branchName, fetch);
    }

    /** The refusal git's own object validation made of what origin served, if that is the failure. */
    private static Optional<BranchLocation> refused(String branchName, GitCommandResult fetch) {
        return FetchRefusal.parse(fetch.stderr())
                .map(refusal -> new BranchLocation.Refused(
                        refusal.report("The task branch " + branchName + " was found on origin")));
    }

    /**
     * The answer in a clone that holds an earlier tracking ref. Origin is asked only about a fetch that
     * ran to its own exit, in a clone that has an origin; only "origin carries it" makes the copy
     * undelivered.
     */
    private BranchLocation heldCopy(
            Path cloneDir, String taskId, String branchName, String trackingRef, GitCommandResult fetch) {
        if (fetch.termination() == Termination.EXITED
                && origin.isConfigured(cloneDir)
                && remoteTip.confirmBranch(cloneDir, taskId) == Carriage.CARRIES) {
            return new BranchLocation.RemoteTracking(
                    new BranchLocation.OriginRead.Undelivered(trackingRef, undelivered(branchName, fetch)));
        }
        return fallBack(branchName, trackingRef, fetch);
    }

    /**
     * The tracking ref already present, as the answer when origin could not deliver a fresher one:
     * unreachable, not configured at all, without the branch, or cut off. It is answered
     * <em>unobserved</em> (design D24 of harden-verification-integrity): a reader may show it and says so, and no write
     * path adopts it or decides on it. The clone's register is whatever an earlier touchpoint fetch
     * left — none for a ref {@code git clone} brought, which the reader classifies {@code
     * Unregistered}, the honest answer offline.
     */
    private static BranchLocation fallBack(String branchName, String trackingRef, GitCommandResult fetch) {
        // throwable-not-subject: git reported a status; nothing was thrown.
        log.debug(
                "touchpoint fetch of {} did not deliver ({}); falling back to the tracking ref {} already present",
                branchName,
                why(fetch).forLog(),
                trackingRef);
        return new BranchLocation.RemoteTracking(new BranchLocation.OriginRead.Unobserved(trackingRef, why(fetch)));
    }

    /** The answer in a clone that holds no copy of the branch: origin's own. */
    private BranchLocation noCopy(Path cloneDir, String taskId, String branchName, GitCommandResult fetch) {
        return switch (remoteTip.confirmBranch(cloneDir, taskId)) {
            case Carriage.ABSENT -> {
                // The fetch failed and origin confirms the branch does not exist, so absence is
                // the right answer — but the failed fetch that led here is worth the trace, since
                // this is the one arm where a failure and a fact look identical (FR5).
                // throwable-not-subject: git reported a status; nothing was thrown.
                log.debug(
                        "narrow fetch of {} failed and origin confirms it is absent ({})",
                        branchName,
                        why(fetch).forLog());
                yield new BranchLocation.NotFound();
            }
            // A cut-off fetch says nothing of the clone, so it stays unestablished (design D13 of
            // fix-torn-pair-read).
            case Carriage.CARRIES ->
                fetch.termination() == Termination.EXITED
                        ? new BranchLocation.Undelivered(undelivered(branchName, fetch))
                        : new BranchLocation.Unavailable(undelivered(branchName, fetch));
            case Carriage.UNKNOWN ->
                new BranchLocation.Unavailable(UntrustedText.factory("origin did not answer whether " + branchName
                        + " exists (" + why(fetch).forLog() + ")"));
        };
    }

    /** Origin carries the branch and the fetch did not deliver it, with git's own words. */
    private static UntrustedText undelivered(String branchName, GitCommandResult fetch) {
        return UntrustedText.factory("origin carries " + branchName + " but the narrow fetch did not deliver it ("
                + why(fetch).forLog() + ")");
    }

    /**
     * Why the narrow fetch did not deliver, as the carrier git's stderr arrived in. Kept typed to
     * its own sinks: a sentence that quotes it takes {@link UntrustedText#forLog()} explicitly, which
     * is what keeps the quoting sentence in the factory's own family rather than the capture's.
     */
    private static UntrustedText why(GitCommandResult fetch) {
        return fetch.failureDetail("narrow fetch");
    }
}
