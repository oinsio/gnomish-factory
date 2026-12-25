package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.BaseRefKind;
import com.github.oinsio.gnomish.app.port.git.BaseRefreshOutcome;
import com.github.oinsio.gnomish.app.port.git.BaseRefusal;
import com.github.oinsio.gnomish.app.port.git.BaseRemedy;
import com.github.oinsio.gnomish.baseref.CheckoutName;
import com.github.oinsio.gnomish.gittransfer.GitTransfer;
import com.github.oinsio.gnomish.gittransfer.Refspec;
import com.github.oinsio.gnomish.gittransfer.TransferSource;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Refreshes the resolved base ref from {@code origin} before a task branch is created, fail-closed:
 * no branch is ever created from a base whose freshness could not be established (FR6).
 *
 * <p>The order is classify, then fetch. A bare commit is recognized without asking anyone; every
 * other name is put to {@code origin} once ({@link RemoteBaseRef}), and its answer decides the
 * refspec — branch into its remote-tracking ref, tag into {@code refs/tags/} without force. Both
 * namespaces at once parks the task rather than picking one (design D11a), and every kind reads its
 * commit back from the destination, never from {@code FETCH_HEAD}.
 *
 * <p>The name {@code HEAD} is refused for every kind before any git command runs ({@link CheckoutName}).
 * Origin may hold a branch or a tag of that name, chosen by whoever pushed it, and the fetch of such a
 * branch would move the tracking ref of the default branch (design D11 of fix-torn-pair-read).
 *
 * <p>What this may change in the operator's clone is exactly the one {@code refs/remotes/origin/<n>}
 * or the one previously-absent {@code refs/tags/<n>} it names, plus the object database. The working
 * tree, the index, {@code HEAD}, every {@code refs/heads/*} and every pre-existing tag are
 * untouched — {@code fetch} touches none of them, which is why D7 of {@code add-git-workflow} could
 * keep forbidding {@code pull} while this change permits fetching.
 *
 * <p>Only the unanswered-remote arm is re-asked under {@link GitInfrastructureRetry}: every refusal
 * here is a deterministic fact about the repository, and spending an infrastructure budget on it
 * would only delay the operator's report. A ref the clone could not read ends the refresh at once as a
 * thrown refusal, since it is no answer about origin (design D11 of fix-torn-pair-read).
 *
 * <p>Implements FR6, FR8, FR9, NFR-P1, NFR-R1 of add-base-ref-resolution; FR12, FR14 of fix-torn-pair-read.
 */
public final class BaseRefresh {

    private final GitRunner runner;
    private final RemoteBaseRef remoteRef;
    private final TagBaseFetch tags;
    private final CommitBaseFetch commits;
    private final GitInfrastructureRetry retry;

    /**
     * @param runner the git subprocess seam; never null
     * @param retry the infrastructure budget an unanswered origin is re-asked under; never null
     */
    public BaseRefresh(GitRunner runner, GitInfrastructureRetry retry) {
        this.runner = runner;
        this.remoteRef = new RemoteBaseRef(runner);
        this.tags = new TagBaseFetch(runner);
        this.commits = new CommitBaseFetch(runner);
        this.retry = retry;
    }

    /**
     * Refreshes {@code ref} in the clone at {@code cloneDir}.
     *
     * @param cloneDir the factory clone, its ref backend already checked; never null
     * @param ref the resolved base ref — a branch name, a tag name, or a commit SHA
     * @return the commit the task branch may start from, or which failure class stopped it
     */
    public BaseRefreshOutcome refresh(Path cloneDir, String ref) {
        return refresh(cloneDir, ref, null);
    }

    /**
     * Refreshes {@code ref}, reading only the namespace {@code pinnedKind} names when one is given.
     *
     * <p>A pinned kind is the remote's own answer from the moment the base was first resolved (D7
     * of add-base-ref-resolution, revised 2026-09-10), so a resume trusts it instead of asking
     * again: without it, a tag pushed later under a pinned branch's name would park every resume of
     * that task under the collision arm below. With no kind — a manual pin, or one written before
     * the kind existed — the name is classified exactly as a fresh claim classifies it.
     *
     * @param cloneDir the factory clone, its ref backend already checked; never null
     * @param ref the base ref — a branch name, a tag name, or a commit SHA
     * @param pinnedKind the namespace to read, or {@code null} to classify {@code ref}
     * @return the commit the task branch may start from, or which failure class stopped it
     * @throws com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException if the clone could not
     *     read the base's ref
     */
    public BaseRefreshOutcome refresh(Path cloneDir, String ref, @Nullable BaseRefKind pinnedKind) {
        Optional<String> violation = CheckoutName.violation(ref);
        if (violation.isPresent()) {
            return new BaseRefreshOutcome.Refused(checkoutReport(ref, violation.get()));
        }
        return retry.until(
                () -> attempt(cloneDir, ref, pinnedKind),
                outcome -> !(outcome instanceof BaseRefreshOutcome.Unavailable));
    }

    private BaseRefreshOutcome attempt(Path cloneDir, String ref, @Nullable BaseRefKind pinnedKind) {
        if (pinnedKind == BaseRefKind.COMMIT) {
            // A pinned commit is an object name, not a ref: it either is in the clone or is fetched
            // by SHA. Falling through to the ref namespaces would re-open the very ambiguity the
            // pin closed.
            return commits.fetch(cloneDir, ref)
                    .orElseGet(() -> new BaseRefreshOutcome.Refused(unheldCommitReport(ref)));
        }
        if (pinnedKind == null && CommitBaseFetch.looksLikeCommit(ref)) {
            Optional<BaseRefreshOutcome> asCommit = commits.fetch(cloneDir, ref);
            if (asCommit.isPresent()) {
                return asCommit.get();
            }
            // A hex-looking name the clone holds no object for and that is too short to fetch by:
            // it may still be an oddly named branch or tag, so it goes to origin like any other.
        }
        boolean readBranches = pinnedKind != BaseRefKind.TAG;
        boolean readTags = pinnedKind != BaseRefKind.BRANCH;
        return switch (remoteRef.read(cloneDir, ref, readBranches, readTags)) {
            case RemoteBaseRef.Held.Branch _ -> fetchBranch(cloneDir, ref);
            case RemoteBaseRef.Held.Tag(String commit) -> tags.fetch(cloneDir, ref, commit);
            case RemoteBaseRef.Held.Both(String branchCommit, String tagCommit) ->
                new BaseRefreshOutcome.Refused(collisionReport(ref, branchCommit, tagCommit));
            case RemoteBaseRef.Held.Absent _ -> new BaseRefreshOutcome.Refused(absentReport(ref, pinnedKind));
            case RemoteBaseRef.Held.NoRemote _ -> new BaseRefreshOutcome.Refused(noRemoteReport(ref));
            case RemoteBaseRef.Held.Unanswered(UntrustedText reason) -> new BaseRefreshOutcome.Unavailable(reason);
        };
    }

    private BaseRefreshOutcome fetchBranch(Path cloneDir, String name) {
        String tracking = "refs/remotes/origin/" + name;
        GitCommandResult fetch = runner.run(
                cloneDir,
                GitTransfer.fetch(TransferSource.ORIGIN, new Refspec("+" + branchRef(name) + ":" + tracking)));
        return RefreshedTip.of(runner, cloneDir, fetch, tracking, name, BaseRefKind.BRANCH);
    }

    private static String branchRef(String name) {
        return BaseRefKind.BRANCH.fullRefName(name).orElseThrow();
    }

    private static String tagRef(String name) {
        return BaseRefKind.TAG.fullRefName(name).orElseThrow();
    }

    private static BaseRefusal checkoutReport(String ref, String violation) {
        return new BaseRefusal(
                UntrustedText.factory("The base '" + ref
                        + "' cannot be refreshed, and origin was not asked for it: a base " + violation + "."),
                new BaseRemedy.Replace());
    }

    private static BaseRefusal collisionReport(String ref, String branchCommit, String tagCommit) {
        return BaseRefusal.replaceable(
                "The base '" + ref + "' names both a branch and a tag on origin, so it names no single commit: "
                        + branchRef(ref) + " is " + branchCommit + ", " + tagRef(ref) + " is " + tagCommit
                        + ". Git would silently prefer the tag; the factory refuses instead, because a tag pushed over "
                        + "a branch name would otherwise redirect the base.",
                "On origin, rename the branch or the tag, whichever is not the base.");
    }

    private static BaseRefusal unheldCommitReport(String ref) {
        // A branch or a tag of the clone that carries this name hides the commit (CommitBaseFetch).
        return BaseRefusal.replaceable(
                "The base commit " + ref + " this task is pinned to cannot be found in this clone under that name, and "
                        + "the name is too short to fetch by.",
                "If this clone has a branch or a tag called '" + ref + "', delete or rename it. Otherwise fetch into "
                        + "this clone a branch of origin that holds the commit.");
    }

    /** Names only the namespace that was read, because a pinned branch may be gone beside a tag of its name. */
    private static BaseRefusal absentReport(String ref, @Nullable BaseRefKind pinnedKind) {
        if (pinnedKind != null) {
            String label = RefreshedTip.label(pinnedKind);
            return BaseRefusal.replaceable(
                    "Origin holds no " + label + " named '" + ref + "', which this task is pinned to.",
                    "Restore the " + label + " '" + ref + "' on origin.");
        }
        return BaseRefusal.replaceable(
                "Origin holds no base named '" + ref + "': neither " + branchRef(ref) + " nor " + tagRef(ref)
                        + " exists there.",
                "Push a branch or a tag called '" + ref + "' to origin.");
    }

    private static BaseRefusal noRemoteReport(String ref) {
        return BaseRefusal.repairable(
                "The base '" + ref + "' cannot be refreshed: this clone has no 'origin' remote to fetch from. "
                        + "An autonomous run needs one, and only a manual 'gnomish run' may branch from a clone's "
                        + "local state.",
                "Configure 'origin' in this clone.");
    }
}
