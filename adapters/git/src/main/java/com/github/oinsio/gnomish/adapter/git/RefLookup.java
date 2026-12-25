package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException;
import java.nio.file.Path;
import java.util.Optional;

/**
 * The one read of a single ref by its full name (design D11 of fix-torn-pair-read): whether the
 * clone holds the ref, the id it holds, or the commit it peels to; and the one door to {@code HEAD},
 * whose judgement is {@link HeadRead}'s.
 *
 * <p>A read has three answers. The ref is present, the ref is absent, or git could not say, and the
 * last is always thrown. Only {@code git show-ref --exists} tells the last two apart, and its exit 2
 * for a missing ref is believed only when git finds {@code main-worktree/HEAD} in the same place:
 * each repository git can read holds that one, and git takes a store that lost its list of tables for
 * an empty one. An empty listing of refs is confirmed the same way ({@link #requireNoneListed}).
 *
 * <p>{@code git rev-parse} is never given a ref name here, because it searches other namespaces too: for
 * a missing {@code refs/heads/x} it answers the id of a tag called {@code refs/heads/x}.
 *
 * <p>Kept in sync with {@link com.github.oinsio.gnomish.gitobjects.GitObjects#ref} and {@link
 * com.github.oinsio.gnomish.gitobjects.GitObjects#head}, which read a ref and {@code HEAD} over bare
 * objects: both ends answer "absent" only when {@code show-ref --exists} exited 2 for the ref and 0
 * for {@code main-worktree/HEAD}, ask the same commands in the same order, repeat the read of a ref
 * once, judge the exits of {@code symbolic-ref} alike, and confirm its exit 1 by {@code show-ref
 * --verify HEAD}. This end keeps the lookup of one name in {@link ShownRef} and the judgement of
 * {@code HEAD} in {@link HeadRead}. The confirmation of a listing has no counterpart there, because
 * that end lists no refs.
 *
 * <p>Implements FR2, FR12, NFR-S1 of fix-torn-pair-read.
 */
// Not a record: this is a behavior-bearing reader over the git seam (a collaborator, not immutable
// data), kept as a plain final class for parity with its siblings in this package.
@SuppressWarnings("ClassCanBeRecord")
final class RefLookup {

    private static final String NAMESPACE = "refs/";
    private static final int MISSING = 2;
    /** The ref every repository holds, also before its first commit and when it is bare. */
    private static final String WITNESS = "main-worktree/HEAD";

    private final GitRunner runner;
    private final HeadRead head;

    RefLookup(GitRunner runner) {
        this.runner = runner;
        this.head = new HeadRead(runner);
    }

    /**
     * Whether the clone holds {@code ref}. A ref that exists and names a missing object is present.
     *
     * @param repo the clone, a worktree of it, or a bare repository; never null
     * @param ref the full ref name, e.g. {@code refs/heads/gnomish/PROJ-1}
     * @return true when git found the ref, false when git reported it as missing from a store it read
     * @throws BranchTipUnavailableException if git answered neither, or reported the ref as missing and
     *     did not find the {@code HEAD} of the main worktree either
     * @throws IllegalArgumentException if {@code ref} does not start with {@code refs/}
     */
    boolean present(Path repo, String ref) {
        requireFullName(ref);
        GitCommandResult asked = exists(repo, ref, ref);
        return switch (asked.exitCode()) {
            case 0 -> true;
            case MISSING -> {
                requireReadStore(repo, ref, "git reports the ref as missing");
                yield false;
            }
            default ->
                throw new BranchTipUnavailableException(
                        ref, ShownRef.COMMAND, asked.exitCode(), asked.stderr().forLog());
        };
    }

    /**
     * Confirms that a listing of refs that printed none is a fact about the clone. Git lists nothing and
     * exits 0 for a store that lost its list of tables too.
     *
     * @param repo the place the listing was made in; never null
     * @param listed what was listed, e.g. {@code refs/heads/gnomish/*}; it names the listing in the
     *     refusal and is not looked up
     * @throws BranchTipUnavailableException if git did not find the {@code HEAD} of the main worktree there
     */
    void requireNoneListed(Path repo, String listed) {
        requireReadStore(repo, listed, "git listed no ref");
    }

    /** Refuses {@code answer}, which says that {@code asked} is not there, when git did not read the store. */
    private void requireReadStore(Path repo, String asked, String answer) {
        GitCommandResult confirmed = exists(repo, WITNESS, asked);
        if (confirmed.exitCode() != 0) {
            throw new BranchTipUnavailableException(
                    asked,
                    ShownRef.COMMAND,
                    confirmed.exitCode(),
                    answer + ", but " + WITNESS + " cannot be read either. "
                            + confirmed.stderr().forLog());
        }
    }

    /** Asks whether {@code asked} exists; a question that was cut off leaves {@code ref} unread. */
    private GitCommandResult exists(Path repo, String asked, String ref) {
        return GitReadGate.answered(ref, ShownRef.COMMAND, runner.run(repo, ShownRef.COMMAND, "--exists", asked));
    }

    /**
     * The id {@code ref} holds, unpeeled: the tag object for an annotated tag. A ref that exists and
     * was not shown may have been created in between, so it is read once more.
     *
     * @param repo the clone, a worktree of it, or a bare repository; never null
     * @param ref the full ref name
     * @return the id, or empty when git reported the ref as missing
     * @throws BranchTipUnavailableException if git could not say, or the ref exists and does not
     *     resolve, as when it names an object the clone does not hold, or git exited zero without
     *     printing one full object id beside exactly this name
     * @throws IllegalArgumentException if {@code ref} does not start with {@code refs/}
     */
    Optional<String> id(Path repo, String ref) {
        requireFullName(ref);
        Optional<String> shown = ShownRef.of(runner, repo, ref).id();
        if (shown.isPresent() || !present(repo, ref)) {
            return shown;
        }
        ShownRef again = ShownRef.of(runner, repo, ref);
        return Optional.of(again.id().orElseThrow(() -> again.unread("the ref exists and does not resolve. ")));
    }

    /**
     * The commit {@code ref} peels to. The id is peeled, never the name, and a full object id is
     * never taken for a ref name.
     *
     * @param repo the clone, a worktree of it, or a bare repository; never null
     * @param ref the full ref name
     * @return the commit's id, or empty when git reported the ref as missing
     * @throws BranchTipUnavailableException as {@link #id} does, and if the object the ref names
     *     does not peel to a commit
     * @throws IllegalArgumentException if {@code ref} does not start with {@code refs/}
     */
    Optional<String> commit(Path repo, String ref) {
        return id(repo, ref)
                .map(id -> VerifiedTip.required(
                        ref,
                        "rev-parse",
                        runner.run(repo, "rev-parse", "--verify", "--quiet", "--end-of-options", id + "^{commit}")));
    }

    /**
     * The id {@code HEAD} of {@code repo} stands at: the id its branch holds, or the one a detached
     * {@code HEAD} holds itself. {@code HEAD} may name a ref outside {@code refs/heads/}, which is
     * read the same way.
     *
     * @param repo the clone, a worktree of it, or a bare repository; never null
     * @return the id, or empty when no commit is checked out: git reported the ref {@code HEAD}
     *     names as missing, as in a repository with no commit yet
     * @throws BranchTipUnavailableException if git could not say what {@code HEAD} names or holds
     */
    Optional<String> head(Path repo) {
        return switch (head.checkout(repo)) {
            case HeadRead.Checkout.Named named -> id(repo, named.ref());
            case HeadRead.Checkout.Detached detached -> Optional.of(detached.id());
        };
    }

    /**
     * The full name of the ref {@code HEAD} of {@code repo} names, whether or not that ref exists.
     *
     * @param repo the clone, a worktree of it, or a bare repository; never null
     * @return the name, or empty for a detached {@code HEAD}, which holds an id of its own
     * @throws BranchTipUnavailableException if git could not say
     */
    Optional<String> headName(Path repo) {
        return switch (head.checkout(repo)) {
            case HeadRead.Checkout.Named named -> Optional.of(named.ref());
            case HeadRead.Checkout.Detached ignored -> Optional.empty();
        };
    }

    /** Both forms of {@code show-ref} take a full name only. */
    private static void requireFullName(String ref) {
        if (!ref.startsWith(NAMESPACE)) {
            throw new IllegalArgumentException("not a full ref name: " + ref);
        }
    }
}
