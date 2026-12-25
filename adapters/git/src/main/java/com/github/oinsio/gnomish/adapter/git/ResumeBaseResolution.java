package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.BaseRefKind;
import com.github.oinsio.gnomish.app.port.git.BaseRefreshOutcome;
import com.github.oinsio.gnomish.app.port.git.BaseRefusal;
import com.github.oinsio.gnomish.app.port.git.BaseRemedy;
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException;
import com.github.oinsio.gnomish.app.port.git.OriginContact;
import com.github.oinsio.gnomish.app.port.git.ResumeBaseOutcome;
import com.github.oinsio.gnomish.baseref.CheckoutName;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The resume-time counterpart of {@link BaseRefresh} (FR12, design D13 of add-base-ref-resolution):
 * a clone with {@code origin} configured narrow-fetches the pinned ref exactly as a fresh claim's
 * base refresh does, reusing {@link BaseRefresh} rather than a second fetch implementation; a clone
 * with no {@code origin} at all reads the ref's LOCAL tip instead of refusing — a resume of a
 * remote-less clone is a legitimate shape a fresh claim never has to handle, since {@code take}
 * fails fast at startup without one (D14) but a resume may outlive the reason for that.
 *
 * <p>Without an {@code origin}, a pin whose kind names a namespace is read by its full ref name through
 * {@link RefLookup}, so a tag of the same short name never answers for the pinned branch. The pin
 * {@code HEAD} of a manual run without {@code --base} has no kind and is the clone's checkout, which
 * {@link RefLookup#head} reads, so a tag called {@code HEAD} never answers for it. A ref the clone could
 * not read is thrown: it is no missing base, and it says nothing of an origin (design D11 of
 * fix-torn-pair-read).
 *
 * <p>With an {@code origin} the same pin is refused before origin is asked: the word names the checkout
 * of the clone the manual run started in, and a branch or a tag that origin holds under it is another
 * base, chosen by whoever pushed it. The clone's own checkout is not read instead, because a claimed
 * run takes no law from the clone's local state. The manual resume does, and the refusal names it. The
 * pin {@code HEAD} with a kind is no such pin, and {@link BaseRefresh} refuses it, again before origin is
 * asked.
 *
 * <p>Implements FR12, D13 of add-base-ref-resolution; FR12, FR14 of fix-torn-pair-read.
 */
final class ResumeBaseResolution {

    /**
     * The refusal of the pin {@code HEAD} with no kind where an origin is configured. A manual run given
     * {@code --base=HEAD} records the same pin, so the text says that no branch or tag was named.
     * The command stands in backticks, because a tracker that renders markdown drops a bare {@code <clone>}.
     */
    private static final BaseRefusal CHECKOUT_NOT_ON_ORIGIN = new BaseRefusal(
            UntrustedText.factory(
                    "The base 'HEAD' cannot be rebound: this task was started from the commit its clone had checked out, "
                            + "with no branch or tag named as its base, and origin holds no such base. A run that claims "
                            + "its task takes the base from origin only, so it will refuse this task every time."),
            new BaseRemedy.ContinueByHand(UntrustedText.factory("Continue the task by hand: check out the branch "
                    + "or the commit it should be based on in the clone, then run "
                    + "`gnomish run --dir=<clone> --resume=<task>`.")));

    private final GitRunner runner;
    private final OriginRemote origin;
    private final BaseRefresh refresh;
    private final RefLookup refs;

    ResumeBaseResolution(GitRunner runner, GitInfrastructureRetry retry) {
        this.runner = runner;
        this.origin = new OriginRemote(runner);
        this.refresh = new BaseRefresh(runner, retry);
        this.refs = new RefLookup(runner);
    }

    /**
     * Resolves {@code ref}'s current tip for a resume rebind.
     *
     * @param cloneDir the factory clone; never null
     * @param ref the task's pinned base ref; never null
     * @param kind the namespace the pin recorded, or {@code null} to classify {@code ref}
     * @return the resolved tip, the refusal of a ref that does not resolve, or the outage of a
     *     configured origin; never null
     * @throws BranchTipUnavailableException if the clone could not read the base's ref, with an origin
     *     or without one
     */
    ResumeBaseOutcome resolve(Path cloneDir, String ref, @Nullable BaseRefKind kind) {
        if (!origin.isConfigured(cloneDir)) {
            // There is no origin to reach, so this bind is local by construction (design D2 of
            // signal-outage-gate-on-origin-contact).
            // Implements FR1 of signal-outage-gate-on-origin-contact.
            return localTip(cloneDir, ref, kind)
                    .<ResumeBaseOutcome>map(
                            commit -> new ResumeBaseOutcome.Bound(ref, commit, OriginContact.CLONE_ONLY))
                    .orElseGet(() -> new ResumeBaseOutcome.Refused(noRemoteUnresolvedReport(ref, kind)));
        }
        if (namesCheckout(ref, kind)) {
            return new ResumeBaseOutcome.Refused(CHECKOUT_NOT_ON_ORIGIN);
        }
        return switch (refresh.refresh(cloneDir, ref, kind)) {
            // The remote-backed path takes the refresh's own answer rather than restating one: it
            // did whatever the refresh did (design D2 of signal-outage-gate-on-origin-contact).
            // Implements FR1 of signal-outage-gate-on-origin-contact.
            case BaseRefreshOutcome.Refreshed(String resolved, String commit, var ignoredKind, OriginContact contact) ->
                new ResumeBaseOutcome.Bound(resolved, commit, contact);
            case BaseRefreshOutcome.Refused(BaseRefusal refusal) -> new ResumeBaseOutcome.Refused(refusal);
            case BaseRefreshOutcome.Unavailable(UntrustedText reason) -> new ResumeBaseOutcome.Unavailable(reason);
        };
    }

    /**
     * The local-only equivalent of the narrow fetch, no network attempted: the ref of that full name
     * where the pin's kind gives one, the clone's checkout for the pin {@code HEAD} with no kind, and
     * otherwise the revision {@code ref}, by {@code rev-parse}.
     *
     * <p>{@code --end-of-options} keeps a pin that begins with {@code -} a revision rather than an
     * option; {@code --} would not, since {@code rev-parse} reads it as the start of a pathspec.
     */
    private Optional<String> localTip(Path cloneDir, String ref, @Nullable BaseRefKind kind) {
        Optional<String> refName = Optional.ofNullable(kind).flatMap(named -> named.fullRefName(ref));
        if (refName.isPresent()) {
            return refs.commit(cloneDir, refName.get());
        }
        if (namesCheckout(ref, kind)) {
            return refs.head(cloneDir);
        }
        return VerifiedTip.read(
                runner.run(cloneDir, "rev-parse", "--verify", "--quiet", "--end-of-options", ref + "^{commit}"));
    }

    /** Whether the pin is the one a manual run without {@code --base} records: the clone's checkout. */
    private static boolean namesCheckout(String ref, @Nullable BaseRefKind kind) {
        return kind == null && CheckoutName.matches(ref);
    }

    private static BaseRefusal noRemoteUnresolvedReport(String ref, @Nullable BaseRefKind kind) {
        if (namesCheckout(ref, kind)) {
            return BaseRefusal.repairable(
                    "The base 'HEAD' cannot be rebound: this task was started from the commit its clone had checked "
                            + "out, and this clone has no commit checked out now, because the ref its HEAD names does not exist.",
                    "Check out the branch or the commit this task should be based on in this clone.");
        }
        return BaseRefusal.replaceable(
                "The base '" + ref + "' cannot be rebound: this clone has no 'origin' remote to fetch from, and '" + ref
                        + "' does not resolve locally either.",
                "Restore '" + ref + "' in this clone, or configure an 'origin' that holds it.");
    }
}
