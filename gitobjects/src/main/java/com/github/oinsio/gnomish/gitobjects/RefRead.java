package com.github.oinsio.gnomish.gitobjects;

import java.util.List;
import java.util.Optional;

/**
 * The read of one ref by its full name over bare objects, behind {@link GitObjects#ref}, and the read
 * of {@code HEAD}, behind {@link GitObjects#head} (design D11 of fix-torn-pair-read). A read has
 * three answers: the ref is present, the ref is absent, or git could not say, and the last is always
 * thrown.
 *
 * <p>The id comes from {@code git show-ref --verify}, which looks up exactly the name it is given.
 * {@code git rev-parse} is never given a ref name here, because for a missing {@code refs/heads/x} it
 * answers the id of a tag called {@code refs/heads/x}. A failed {@code --verify} is no answer, since
 * it exits 128 alike for a missing ref and for a store it could not open. {@code git show-ref
 * --exists} is asked then, which exits 2 for a missing ref. A ref that exists may have been created in
 * between, so it is read once more.
 *
 * <p>Its exit 2 is not yet an absent ref. Git takes a store that lost its list of tables for an empty
 * one, and calls every ref of it missing. Each repository git can read holds {@code
 * main-worktree/HEAD}, so a missing ref is absent only when git finds that one in the same place. The
 * plain {@code HEAD} does not serve, because a linked worktree keeps its own outside the store.
 *
 * <p>{@code HEAD} is no name to look up either: with its branch gone, {@code git rev-parse HEAD}
 * answers the commit of a ref called {@code refs/tags/HEAD}, and {@code show-ref --exists HEAD} says
 * that it exists. {@code git symbolic-ref} is asked what it names, and that ref is read by the rule
 * above. Its exit 1 is not yet a detached {@code HEAD}: git gives it, without a word, for a store that
 * lost its list of tables too, because it takes that store for an empty one. So {@code git show-ref
 * --verify HEAD} confirms it. A full object id is a detached {@code HEAD}, and anything else is
 * unavailability.
 *
 * <p>Kept in sync with {@code RefLookup} of {@code :adapters:git}, which reads a ref and {@code HEAD}
 * over the factory's own git runner: both answer "absent" only when {@code show-ref --exists} exited
 * 2 for the ref and 0 for {@code main-worktree/HEAD}, ask the same commands in the same order, repeat
 * the read of a ref once, judge the exits of {@code symbolic-ref} alike, and confirm its exit 1 by
 * {@code show-ref --verify HEAD}.
 *
 * <p>Implements FR12 of fix-torn-pair-read.
 *
 * @param exec the git launcher over the repository's git dir
 */
record RefRead(GitExec exec) {

    private static final String COMMAND = "show-ref";
    private static final String NAMESPACE = "refs/";
    private static final int MISSING = 2;
    /** The ref every repository holds, also before its first commit and when it is bare. */
    private static final String WITNESS = "main-worktree/HEAD";

    private static final String HEAD_COMMAND = "symbolic-ref";
    private static final int DETACHED = 1;

    /** The commit {@code ref} peels to, or empty when git reported the ref as missing. */
    Optional<ObjectId> commit(String ref) {
        if (!ref.startsWith(NAMESPACE)) {
            throw new IllegalArgumentException("not a full ref name: " + ref);
        }
        GitExec.Result first = show(ref);
        if (first.exitCode() == 0) {
            return Optional.of(peeled(ref, first));
        }
        if (!present(ref)) {
            return Optional.empty();
        }
        GitExec.Result again = show(ref);
        if (again.exitCode() == 0) {
            return Optional.of(peeled(ref, again));
        }
        throw unread(ref, COMMAND, again, "the ref exists and does not resolve. ");
    }

    /** The checked-out commit, or empty when git reported the ref {@code HEAD} names as missing. */
    Optional<ObjectId> head() {
        GitExec.Result asked = exec.run(List.of(HEAD_COMMAND, "--quiet", GitObjects.HEAD));
        return switch (asked.exitCode()) {
            case 0 -> commit(named(asked));
            case DETACHED -> Optional.of(detached());
            default -> throw unread(GitObjects.HEAD, HEAD_COMMAND, asked, "");
        };
    }

    /** The one full ref name {@code symbolic-ref} printed; an answer of any other form is refused. */
    private static String named(GitExec.Result asked) {
        String line = asked.stdoutText();
        if (!line.startsWith(NAMESPACE) || line.indexOf('\n') != line.length() - 1) {
            throw unread(GitObjects.HEAD, HEAD_COMMAND, asked, "it did not print one full ref name. ");
        }
        return line.substring(0, line.length() - 1);
    }

    /** The commit a detached {@code HEAD} holds; a {@code HEAD} git shows no id for is unread, never detached. */
    private ObjectId detached() {
        GitExec.Result shown = show(GitObjects.HEAD);
        if (shown.exitCode() != 0) {
            throw unread(GitObjects.HEAD, COMMAND, shown, "");
        }
        return peeled(GitObjects.HEAD, shown);
    }

    private boolean present(String ref) {
        GitExec.Result asked = exists(ref);
        return switch (asked.exitCode()) {
            case 0 -> true;
            case MISSING -> {
                requireReadStore(ref);
                yield false;
            }
            default -> throw unread(ref, COMMAND, asked, "");
        };
    }

    /** Refuses the answer that {@code ref} is missing when it comes from a store git did not read. */
    private void requireReadStore(String ref) {
        GitExec.Result confirmed = exists(WITNESS);
        if (confirmed.exitCode() != 0) {
            throw unread(
                    ref,
                    COMMAND,
                    confirmed,
                    "git reports the ref as missing, but " + WITNESS + " cannot be read either. ");
        }
    }

    private GitExec.Result exists(String asked) {
        return exec.run(List.of(COMMAND, "--exists", asked));
    }

    private GitExec.Result show(String ref) {
        return exec.run(List.of(COMMAND, "--verify", ref));
    }

    /** The commit of the id git showed. The id is peeled, never the name: git takes no full id for a ref name. */
    private ObjectId peeled(String ref, GitExec.Result shown) {
        String revision = shownId(ref, shown).hex() + "^{commit}";
        GitExec.Result peeled = exec.run(List.of("rev-parse", "--verify", "--quiet", "--end-of-options", revision));
        if (peeled.exitCode() != 0) {
            throw unread(ref, "rev-parse", peeled, "what it names does not peel to a commit. ");
        }
        return CommitBuilder.objectId(peeled, "rev-parse");
    }

    /** The id of the one line {@code <id> <ref>}; an answer of any other form is refused. */
    private static ObjectId shownId(String ref, GitExec.Result shown) {
        String line = shown.stdoutText();
        String rest = " " + ref + "\n";
        try {
            return new ObjectId(line.endsWith(rest) ? line.substring(0, line.length() - rest.length()) : "");
        } catch (IllegalArgumentException malformed) {
            throw new GitObjectsException(
                    "could not read " + ref + ": git show-ref exited 0 without printing one full object id beside it",
                    malformed);
        }
    }

    private static GitObjectsException unread(String ref, String command, GitExec.Result result, String what) {
        return new GitObjectsException("could not read " + ref + ": git " + command + " exited " + result.exitCode()
                + ": " + what + result.stderr().strip());
    }
}
