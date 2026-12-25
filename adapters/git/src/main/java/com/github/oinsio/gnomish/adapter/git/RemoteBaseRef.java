package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.BaseRefKind;
import com.github.oinsio.gnomish.subprocess.Termination;
import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import java.util.Optional;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Asks {@code origin}, in one refs read, which namespace it holds a base name in — {@code git
 * ls-remote origin refs/heads/<n> refs/tags/<n>} (design D11a).
 *
 * <p>Classifying before fetching, rather than trying a branch refspec and reading absence out of a
 * failed fetch, is the rule {@link UndeliveredFetchClassifier} and {@link RemoteBranchTip} already carry:
 * only a remote that actually answered may put a ref's absence on the record. It also makes the
 * collision arm expressible at all — and that arm is the security half. Git resolves an unqualified
 * ambiguous name <em>to the tag</em>, silently; a factory inheriting that preference would let
 * whoever can push a tag redirect a task's base onto their own commit. So a name origin holds in
 * both namespaces is {@link Held.Both}, which parks the task naming both commits, and never a pick.
 *
 * <p>Implements FR6, FR9, NFR-P1 of add-base-ref-resolution.
 */
@UntrustedParser
final class RemoteBaseRef {

    /** {@code <sha>\t<ref>} — {@code ls-remote}'s only output shape. */
    private static final Pattern REF_LINE = Pattern.compile("^(\\S+)\\s+(\\S+)$");

    private final GitRunner runner;
    private final OriginRemote origin;

    RemoteBaseRef(GitRunner runner) {
        this.runner = runner;
        this.origin = new OriginRemote(runner);
    }

    /** What one refs read established about where {@code origin} holds a base name. */
    sealed interface Held {

        /** Origin holds it only as a branch. */
        record Branch(String commit) implements Held {}

        /** Origin holds it only as a tag; {@code commit} is the tag object, not yet peeled. */
        record Tag(String commit) implements Held {}

        /**
         * Origin holds it as both, so the name names nothing on its own.
         *
         * @param branchCommit what {@code refs/heads/<n>} points at
         * @param tagCommit what {@code refs/tags/<n>} points at
         */
        record Both(String branchCommit, String tagCommit) implements Held {}

        /** Origin answered and holds the name in neither namespace — a fact, so never retried. */
        record Absent() implements Held {}

        /** The clone has no {@code origin} to ask: deterministic, and a misconfiguration. */
        record NoRemote() implements Held {}

        /** Origin never answered — the one arm the infrastructure budget is spent on. */
        record Unanswered(UntrustedText reason) implements Held {}
    }

    /**
     * Reads which of the asked-for namespaces {@code origin} holds {@code name} in.
     *
     * <p>Asking for one namespace only is the shape a resume takes when the task's pin already
     * records which namespace origin held the name in (D7 of add-base-ref-resolution, revised
     * 2026-09-10). The collision arm is then structurally unreachable, which is the point: the
     * pinned kind IS the remote fact, established when the base was first resolved, so a name later
     * reused in the other namespace can neither redirect the task nor park it.
     *
     * @param cloneDir the factory clone the read runs from; never null
     * @param name a base ref name, neither {@code refs/}-qualified nor a pattern
     * @param branches true to look in {@code refs/heads/}
     * @param tags true to look in {@code refs/tags/}
     * @return the namespace answer, or why none could be established
     */
    Held read(Path cloneDir, String name, boolean branches, boolean tags) {
        String branchRef = BaseRefKind.BRANCH.fullRefName(name).orElseThrow();
        String tagRef = BaseRefKind.TAG.fullRefName(name).orElseThrow();
        GitCommandResult refs = branches && tags
                ? LsRemote.refs(runner, cloneDir, branchRef, tagRef)
                : LsRemote.refs(runner, cloneDir, branches ? branchRef : tagRef);
        if (refs.termination() != Termination.EXITED || refs.exitCode() != 0) {
            // A clone with no origin was never going to answer, and re-asking it spends an
            // infrastructure budget on a settled fact — the same split the default-branch read makes.
            if (!origin.isConfigured(cloneDir)) {
                return new Held.NoRemote();
            }
            return new Held.Unanswered(refs.failureDetail("base refs read"));
        }
        @Nullable
        String branch =
                branches ? commitAt(refs.stdout().forParsing(), branchRef).orElse(null) : null;
        @Nullable
        String tag = tags ? commitAt(refs.stdout().forParsing(), tagRef).orElse(null) : null;
        // A listed ref whose first field is no full object id is neither a base nor an absence
        // (FR17 of fix-terminal-receipt-convergence): the read answered nothing usable about it.
        if (branch != null && !VerifiedTip.isObjectId(branch)) {
            return malformed(branchRef);
        }
        if (tag != null && !VerifiedTip.isObjectId(tag)) {
            return malformed(tagRef);
        }
        return classify(branch, tag);
    }

    private static Held malformed(String ref) {
        return new Held.Unanswered(
                UntrustedText.factory("the base refs read exited 0 but listed " + ref + " without a full object id"));
    }

    private static Held classify(@Nullable String branch, @Nullable String tag) {
        if (branch != null && tag != null) {
            return new Held.Both(branch, tag);
        }
        if (branch != null) {
            return new Held.Branch(branch);
        }
        return tag != null ? new Held.Tag(tag) : new Held.Absent();
    }

    /**
     * The commit {@code ls-remote} listed for exactly {@code ref}. The equality is deliberate: the
     * peeled {@code refs/tags/<n>^{}} line an annotated tag can produce names a different object,
     * and taking it for the tag's own would report a commit the tag ref does not point at.
     *
     * <p>@UntrustedParser warrant (design D11): what the parse yields is group 1 of {@link
     * #REF_LINE}, a field of a line whose ref field equalled a name the factory asked for, which
     * {@link #read} refuses unless it is one full object id — a revision argument and an equality
     * subject, never text shown to a reader.
     */
    private static Optional<String> commitAt(String stdout, String ref) {
        return stdout.lines()
                .map(REF_LINE::matcher)
                .filter(line -> line.matches() && line.group(2).equals(ref))
                .map(line -> line.group(1))
                .findFirst();
    }
}
