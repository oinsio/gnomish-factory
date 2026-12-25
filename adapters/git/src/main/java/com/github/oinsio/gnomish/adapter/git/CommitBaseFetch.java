package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.BaseRefKind;
import com.github.oinsio.gnomish.app.port.git.BaseRefreshOutcome;
import com.github.oinsio.gnomish.app.port.git.OriginContact;
import com.github.oinsio.gnomish.gittransfer.GitTransfer;
import com.github.oinsio.gnomish.gittransfer.Refspec;
import com.github.oinsio.gnomish.gittransfer.TransferSource;
import com.github.oinsio.gnomish.subprocess.Termination;
import java.nio.file.Path;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The bare-commit half of the base refresh: a commit has no tip to refresh, so the only question is
 * whether the clone holds it. Present — the usual manual {@code --base <sha>} case — costs zero
 * network; absent, it is fetched by SHA and verified again, and no ref is written for it at all.
 *
 * <p>No private ref guards the fetched object: the task-creation commit references it seconds
 * later, far inside git's prune grace, and a ref would only be one more thing to clean up
 * ({@code docs/adr/0006-base-refresh-fetch.md}).
 *
 * <p>A fetch that failed while origin answers is a task-level park, not an outage. It is told apart from
 * an outage by the same rule the rest of the refresh uses: the object is read back, and origin is asked
 * a second question. Two causes remain, and nothing here separates them. Origin may refuse
 * fetch-by-SHA: protocol v2 takes any want and the public forges all serve it, so that is a self-hosted
 * server's configuration ({@code uploadpack.allowAnySHA1InWant}). Or the clone could not store what
 * origin sent. The report gives git's words and names both ({@link UndeliveredBase}).
 *
 * <p>Implements FR6, FR8, FR9 of add-base-ref-resolution; FR5 of own-git-transfer-argv; FR15 of
 * fix-torn-pair-read.
 */
final class CommitBaseFetch {

    /**
     * What may be a commit SHA rather than a ref name: hex, and at least git's own minimum
     * abbreviation. An abbreviation is accepted only from the clone's own object database — the
     * fetch below needs a full name — which is what keeps a manual {@code --base 1a2b3c4} working
     * offline while never sending a guess to a remote.
     */
    private static final Pattern HEX = Pattern.compile("[0-9a-fA-F]{7,64}");

    /** The two full object-name lengths git has: SHA-1 and SHA-256. Only these may be fetched. */
    private static final int SHA1_LENGTH = 40;

    private static final int SHA256_LENGTH = 64;

    private final GitRunner runner;
    private final OriginProbe probe;

    CommitBaseFetch(GitRunner runner) {
        this.runner = runner;
        this.probe = new OriginProbe(runner);
    }

    /**
     * Whether {@code ref} could name a commit object rather than a branch or a tag. A candidate
     * only: {@link #fetch} still falls back to the ref namespaces when the clone holds no such
     * object and the name is too short to ask origin about.
     */
    static boolean looksLikeCommit(String ref) {
        return HEX.matcher(ref).matches();
    }

    /**
     * Establishes that the clone holds {@code sha} as a commit, fetching it when it does not.
     *
     * @param cloneDir the factory clone; never null
     * @param sha the candidate commit name, already {@link #looksLikeCommit} accepted
     * @return the resolved full commit name, a refusal, or empty when {@code sha} is an
     *     abbreviation the clone does not hold — the caller then asks origin about it as a ref name
     */
    Optional<BaseRefreshOutcome> fetch(Path cloneDir, String sha) {
        Optional<String> present = commit(cloneDir, sha);
        if (present.isPresent()) {
            // The object was already here, so nothing was asked of origin — design D2 of
            // signal-outage-gate-on-origin-contact labels the path, it does not read git's output.
            // Implements FR1 of signal-outage-gate-on-origin-contact.
            return Optional.of(
                    new BaseRefreshOutcome.Refreshed(sha, present.get(), BaseRefKind.COMMIT, OriginContact.CLONE_ONLY));
        }
        if (sha.length() != SHA1_LENGTH && sha.length() != SHA256_LENGTH) {
            return Optional.empty();
        }
        GitCommandResult fetch = runner.run(cloneDir, GitTransfer.fetch(TransferSource.ORIGIN, new Refspec(sha)));
        // Past the fetch, so this return is reached only by way of a round trip (design D2).
        // Implements FR1 of signal-outage-gate-on-origin-contact.
        return Optional.of(commit(cloneDir, sha)
                .<BaseRefreshOutcome>map(resolved ->
                        new BaseRefreshOutcome.Refreshed(sha, resolved, BaseRefKind.COMMIT, OriginContact.CONTACTED))
                .orElseGet(() -> unresolved(cloneDir, sha, fetch)));
    }

    /**
     * Which failure class a fetch that delivered no object belongs to. Unlike a branch or a tag,
     * whose presence on origin was already established by a refs read, a commit is asked for
     * blind — so git's non-zero exit alone cannot say whether the remote declined to serve it or
     * was never reachable in the first place. The probe asks that question directly rather than
     * reading it out of git's (localized, unstable) wording. An origin that answers may still not be the
     * one that failed, so the refusal names the clone's failure to store beside it.
     */
    private BaseRefreshOutcome unresolved(Path cloneDir, String sha, GitCommandResult fetch) {
        // Asked first, before the probe (design D4 of own-git-transfer-argv): validation refused
        // what origin served, so origin answered and the object is the finding.
        Optional<FetchRefusal> refusal = FetchRefusal.parse(fetch.stderr());
        if (refusal.isPresent()) {
            return new BaseRefreshOutcome.Refused(
                    refusal.get().refusalOfBase("The base commit " + sha + " was served by origin"));
        }
        if (fetch.termination() != Termination.EXITED || !probe.answers(cloneDir)) {
            return new BaseRefreshOutcome.Unavailable(fetch.failureDetail("commit fetch of " + sha));
        }
        return new BaseRefreshOutcome.Refused(UndeliveredBase.ofCommit(
                fetch.failureDetail("commit fetch"),
                "The base commit " + sha
                        + " is not in this clone, and the fetch from origin, which is reachable, did not deliver it",
                "whether the server speaks git protocol v0 without 'uploadpack.allowAnySHA1InWant', because such a"
                        + " server refuses to serve a commit by name: enable it there. If origin no longer holds the"
                        + " commit, push a branch that holds it"));
    }

    /**
     * The full commit name {@code revision} resolves to in this clone, or empty when it holds none.
     * A pinned {@code COMMIT} kind reaches here without passing {@link #looksLikeCommit}, so
     * {@code --end-of-options} guards the one arm where {@code revision} is not known to be hex.
     *
     * <p>A name a ref answers to is refused rather than resolved. {@code rev-parse} applies the
     * whole gitrevisions lookup order, so a local branch or tag that happens to be named in hex
     * ({@code refs/heads/fcd49bc0ae}) wins over the object of the same abbreviation — and the
     * refresh would then report the operator's own stale ref as this claim's base commit, with no
     * fetch and no refusal: precisely the redirection ADR 0006 exists to close. Refusing hands an
     * unpinned name on to the ref namespaces, where origin decides it, and turns a pinned
     * {@code COMMIT} into a report instead of a wrong base.
     */
    private Optional<String> commit(Path cloneDir, String revision) {
        if (!isFullObjectName(revision) && namesRef(cloneDir, revision)) {
            return Optional.empty();
        }
        return VerifiedTip.read(
                runner.run(cloneDir, "rev-parse", "--verify", "--quiet", "--end-of-options", revision + "^{commit}"));
    }

    /**
     * Whether {@code revision} is a whole object name. Git ignores any ref whose name is one, so
     * these resolve to the object no matter what the clone holds under that name — which is why the
     * guard above is the abbreviation arm's alone, and why a full name is also the only one this
     * class will fetch by.
     */
    private static boolean isFullObjectName(String revision) {
        return revision.length() == SHA1_LENGTH || revision.length() == SHA256_LENGTH;
    }

    /**
     * Whether this clone answers {@code revision} out of a ref namespace. {@code
     * --symbolic-full-name} prints the ref a name resolves to and nothing at all for an object, so
     * the question is asked of git's own lookup order rather than of a list of namespaces kept here.
     */
    private boolean namesRef(Path cloneDir, String revision) {
        GitCommandResult answer = runner.run(
                cloneDir, "rev-parse", "--verify", "--quiet", "--symbolic-full-name", "--end-of-options", revision);
        // A yes/no answer, not a tip: the ref name printed is not an object id, so it is never read
        // through VerifiedTip (F105) and no text leaves the carrier.
        return answer.termination() == Termination.EXITED
                && answer.exitCode() == 0
                && !answer.stdout().isBlank();
    }
}
