package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException;
import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import java.nio.file.Path;
import java.util.Optional;

/**
 * What one {@code git show-ref --verify <name>} answered. The command looks up exactly the name it is
 * given and prints {@code <id> <name>}. {@link RefLookup} asks it about a ref and {@link HeadRead} about
 * {@code HEAD}.
 *
 * <p>A lookup git refused says nothing of why, because git exits 128 alike for a missing ref and for a
 * store it could not open. The asker decides what follows.
 *
 * <p>Implements FR12, NFR-S1 of fix-torn-pair-read.
 *
 * @param name the full ref name, or {@code HEAD}
 * @param answer the invocation's outcome, which ran to its own exit
 */
@UntrustedParser
record ShownRef(String name, GitCommandResult answer) {

    /** The subcommand, for this lookup and for the question whether a ref exists. */
    static final String COMMAND = "show-ref";

    /**
     * Asks git for {@code name} in {@code repo}.
     *
     * @throws BranchTipUnavailableException if the invocation did not run to its own exit
     */
    static ShownRef of(GitRunner runner, Path repo, String name) {
        return new ShownRef(name, GitReadGate.answered(name, COMMAND, runner.run(repo, COMMAND, "--verify", name)));
    }

    /**
     * The id git showed for the name, unpeeled, or empty when git refused the lookup.
     *
     * @throws BranchTipUnavailableException if git exited zero without printing one full object id beside
     *     exactly this name
     */
    Optional<String> id() {
        if (answer.exitCode() != 0) {
            return Optional.empty();
        }
        // @UntrustedParser warrant (design D11 of type-untrusted-text): the whole answer is one full
        //     object id followed by the name the factory asked for. The id alone leaves, as a
        //     revision argument and an equality subject.
        String line = answer.stdout().forParsing();
        String rest = " " + name + "\n";
        String id = line.endsWith(rest) ? line.substring(0, line.length() - rest.length()) : "";
        return Optional.of(VerifiedTip.shaped(name, COMMAND, id, answer));
    }

    /** The refusal of the name with git's own words after {@code finding}, which may be empty. */
    BranchTipUnavailableException unread(String finding) {
        return new BranchTipUnavailableException(
                name, COMMAND, answer.exitCode(), finding + answer.stderr().forLog());
    }
}
