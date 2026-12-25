package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException;
import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import java.nio.file.Path;

/**
 * What {@code HEAD} of a repository holds: the name of a ref, or an id of its own (design D11 of
 * fix-torn-pair-read). {@link RefLookup} is its one caller and the door every reader of {@code HEAD}
 * comes through.
 *
 * <p>{@code HEAD} is no name to look up: with its branch gone, {@code git rev-parse HEAD} answers the
 * commit of a ref called {@code refs/tags/HEAD}. {@code git symbolic-ref} is asked what it names. Its
 * exit 1 is not yet a detached {@code HEAD}, because git gives it, without a word, for a store that
 * lost its list of tables too. So {@code git show-ref --verify HEAD} confirms it: a full object id is a
 * detached {@code HEAD}, and anything else is unavailability.
 *
 * <p>{@code GitObjects.head} of {@code :gitobjects} makes the same judgement over bare objects. The
 * comment of {@link RefLookup} says what a change here must keep alike.
 *
 * <p>Implements FR12, NFR-S1 of fix-torn-pair-read.
 */
// Not a record: a behavior-bearing reader over the git seam, like its siblings in this package.
@SuppressWarnings("ClassCanBeRecord")
@UntrustedParser
final class HeadRead {

    private static final String HEAD = "HEAD";
    private static final String NAMESPACE = "refs/";
    private static final String COMMAND = "symbolic-ref";
    private static final int DETACHED = 1;

    private final GitRunner runner;

    HeadRead(GitRunner runner) {
        this.runner = runner;
    }

    /**
     * What {@code HEAD} holds. The id of a detached one is the id its confirmation showed, so no reader
     * asks for it a second time.
     */
    sealed interface Checkout {

        /**
         * {@code HEAD} names a ref, which may not exist.
         *
         * @param ref the full name of that ref
         */
        record Named(String ref) implements Checkout {}

        /**
         * {@code HEAD} is detached.
         *
         * @param id the id it holds itself
         */
        record Detached(String id) implements Checkout {}
    }

    /**
     * The one judgement of what {@code HEAD} holds. Only a possible detached one takes a second process.
     *
     * @param repo the clone, a worktree of it, or a bare repository; never null
     * @throws BranchTipUnavailableException if git could not say
     */
    Checkout checkout(Path repo) {
        GitCommandResult asked = GitReadGate.answered(HEAD, COMMAND, runner.run(repo, COMMAND, "--quiet", HEAD));
        return switch (asked.exitCode()) {
            case 0 -> new Checkout.Named(named(asked));
            case DETACHED -> detached(ShownRef.of(runner, repo, HEAD));
            default -> throw unread(asked);
        };
    }

    /** The one full ref name {@code symbolic-ref} printed; an answer of any other form is refused. */
    private static String named(GitCommandResult asked) {
        // @UntrustedParser warrant (design D11 of type-untrusted-text): the whole answer is one line
        //     that starts with refs/, so it holds no option prefix. The name leaves as an argument of
        //     show-ref, which takes it literally, as the subject of a refusal, and as an equality
        //     subject.
        String line = asked.stdout().forParsing();
        if (!line.startsWith(NAMESPACE) || line.indexOf('\n') != line.length() - 1) {
            throw unread(asked);
        }
        return line.substring(0, line.length() - 1);
    }

    /** A {@code HEAD} git shows no id for is unread, never detached. */
    private static Checkout detached(ShownRef shown) {
        return new Checkout.Detached(shown.id().orElseThrow(() -> shown.unread("")));
    }

    private static BranchTipUnavailableException unread(GitCommandResult asked) {
        return new BranchTipUnavailableException(
                HEAD, COMMAND, asked.exitCode(), asked.stderr().forLog());
    }
}
