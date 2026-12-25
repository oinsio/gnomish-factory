package com.github.oinsio.gnomish.gitobjects;

import com.github.oinsio.gnomish.subprocess.ProcessLaunch;
import com.github.oinsio.gnomish.subprocess.ProcessSupervisor;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Facade for reading and writing git objects over a bare repository — no working copy, no checkout,
 * no hooks (design D19). {@link #ref} reads one ref by its full name, {@link #head} the checked-out
 * commit, {@link #resolveRef} resolves a revision to its commit, {@link #readBlob} reads a file's
 * bytes at a commit under a size cap, {@link #historyContains} asks whether a message is reachable,
 * and {@link #commit} builds a plumbing commit and advances a ref with an atomic compare-and-swap.
 * The caller supplies all commit metadata, so fixed inputs yield a fixed commit id.
 *
 * <p>It works over any {@code .git}, of a container run's factory clone and of a host clone. It needs
 * a git dir and a temp dir, never a worktree, a box or the worktree's index lock, so the cleanup
 * commit of both media is written through it (design D8 of fix-terminal-receipt-convergence).
 *
 * <p>Kept in sync with {@code RefLookup} of {@code :adapters:git} in {@link #ref} and {@link #head}:
 * "absent" only when git reported the ref missing. {@link RefRead} holds the rule.
 *
 * <p>Implements FR25 of add-sandbox-core; FR12 of fix-torn-pair-read.
 */
public final class GitObjects {

    /** The name of the checkout, spelled once for every wiring above (design D12 of add-base-ref-resolution). */
    public static final String HEAD = "HEAD";

    private final GitExec exec;
    private final CommitBuilder commitBuilder;
    private final RefRead refs;

    private GitObjects(GitExec exec, Path tempDir) {
        this.exec = exec;
        this.commitBuilder = new CommitBuilder(exec, tempDir);
        this.refs = new RefRead(exec);
    }

    /** Opens the library against a factory-owned git dir, using {@code tempDir} for private indexes. */
    public static GitObjects open(Path gitDir, Path tempDir) {
        return open(gitDir, tempDir, "git");
    }

    /** Test seam: as {@link #open(Path, Path)} but with an explicit git binary. */
    public static GitObjects open(Path gitDir, Path tempDir, String gitBinary) {
        // Local Defaults of a leaf with no second production form (design D16 as amended of
        // fix-terminal-receipt-convergence); a spec hands a fake launch to GitExec.
        return new GitObjects(
                new GitExec(gitDir, gitBinary, new ProcessSupervisor(), ProcessLaunch.grouped()), tempDir);
    }

    /**
     * The commit the ref of this full name peels to, or empty when git reported the ref as missing.
     *
     * @throws GitObjectsException if git could not say, or the ref exists and names no commit
     * @throws IllegalArgumentException if {@code ref} does not start with {@code refs/}
     */
    public Optional<ObjectId> ref(String ref) {
        return refs.commit(ref);
    }

    /**
     * The checked-out commit, or empty when git reported the ref {@code HEAD} names as missing.
     * @throws GitObjectsException if git could not say, a {@link MissingRepositoryException} without a git dir
     */
    public Optional<ObjectId> head() {
        return refs.head();
    }

    /**
     * Resolves a revision (an object id, {@code <id>^}, one an operator wrote) to its commit, or empty
     * when it does not resolve for any reason. A ref name is read by {@link #ref}. The argument follows
     * {@code --end-of-options}, since {@code --} would start a <em>pathspec</em> in {@code rev-parse}.
     */
    public Optional<ObjectId> resolveRef(String revision) {
        GitExec.Result result =
                exec.run(List.of("rev-parse", "--verify", "--quiet", "--end-of-options", revision + "^{commit}"));
        if (result.exitCode() != 0) {
            return Optional.empty();
        }
        // A zero exit with no full object id is refused as the library's own failure, never an
        // IllegalArgumentException its callers do not classify (FR17 of fix-terminal-receipt-convergence).
        return Optional.of(CommitBuilder.objectId(result, "rev-parse"));
    }

    /**
     * Reads the blob at {@code path} in {@code commit}'s tree, up to {@code sizeCap} bytes. Throws
     * {@link MissingObjectException} if the path is not a blob in that commit and {@link
     * BlobTooLargeException} if it exceeds the cap — never a silent truncation of factory state.
     */
    public byte[] readBlob(ObjectId commit, String path, long sizeCap) {
        TreePaths.validate(path);
        if (sizeCap <= 0) {
            throw new IllegalArgumentException("sizeCap must be positive: " + sizeCap);
        }
        GitExec.Result result =
                exec.run(List.of("cat-file", "blob", commit.hex() + ":" + path), null, Map.of(), sizeCap);
        if (result.exitCode() != 0) {
            throw new MissingObjectException("no blob at '" + path + "' in " + commit.hex() + ": "
                    + result.stderr().strip());
        }
        if (result.overflowed()) {
            throw new BlobTooLargeException("blob at '" + path + "' exceeds " + sizeCap + " bytes");
        }
        return result.stdout();
    }

    /**
     * True when {@code path} exists in {@code commit}'s tree — as a blob or a tree — answered
     * from bare objects via {@code cat-file -e}, no checkout (the sandboxed leg of builtin
     * existence checks, FR21). Throws {@link InvalidTreePathException} for a path that is
     * absolute, escapes, or touches {@code .git}.
     */
    public boolean exists(ObjectId commit, String path) {
        TreePaths.validate(path);
        return exec.run(List.of("cat-file", "-e", commit.hex() + ":" + path)).exitCode() == 0;
    }

    /**
     * Lists the entries of the tree at {@code path} in {@code commit} — the bare-objects answer to
     * "what is in this directory", for a law reader that binds by ref and never checks anything out
     * (design D12 of add-base-ref-resolution). Regular files, directories, and symlinks come back as
     * distinct {@link TreeEntry.Kind}s, so a caller that must refuse a symlinked law file can.
     *
     * <p>Throws {@link MissingObjectException} when {@code path} is not a tree in that commit —
     * absent, or a blob. An empty listing means an empty directory, never a wrong path.
     *
     * <p>Implements FR11 of add-base-ref-resolution.
     *
     * @return the directory's entries, in git's own order
     */
    public List<TreeEntry> listTree(ObjectId commit, String path) {
        TreePaths.validate(path);
        GitExec.Result result = exec.run(List.of("ls-tree", "-z", commit.hex() + ":" + path));
        if (result.exitCode() != 0) {
            throw new MissingObjectException("no tree at '" + path + "' in " + commit.hex() + ": "
                    + result.stderr().strip());
        }
        return TreeListing.parse(result.stdoutText());
    }

    /**
     * What changed between two commits' trees: every differing path with its change kind and the
     * lines it gained and lost, in git's order. Renames are not detected, so a moved file is a
     * deletion and an addition (design D2 as amended 2026-12-04 of harden-verification-integrity).
     * Throws {@link MissingObjectException} when git cannot read either commit.
     *
     * <p>Implements FR3, FR4 of harden-verification-integrity.
     */
    public List<TreeChange> listChanges(ObjectId from, ObjectId to) {
        GitExec.Result result = exec.run(List.of(
                "diff-tree", "-r", "-z", "--no-renames", "--no-textconv", "--raw", "--numstat", from.hex(), to.hex()));
        if (result.exitCode() != 0) {
            throw new MissingObjectException("no diff from " + from.hex() + " to " + to.hex() + ": "
                    + result.stderr().strip());
        }
        return TreeChanges.parse(result.stdoutText());
    }

    /**
     * True when a commit whose message carries {@code messageFragment} verbatim is reachable from
     * {@code commit} — the bare-objects answer to a history question a working copy would answer
     * with {@code git log}. The fragment is matched as a fixed string, never as a pattern, and the
     * walk stops at the first match.
     *
     * @param messageFragment the literal text to look for in each commit message; never blank
     */
    public boolean historyContains(ObjectId commit, String messageFragment) {
        if (messageFragment.isBlank()) {
            throw new IllegalArgumentException("messageFragment must not be blank");
        }
        GitExec.Result result = exec.run(
                List.of("rev-list", "--max-count=1", "--fixed-strings", "--grep=" + messageFragment, commit.hex()));
        // "a commit id was printed": rev-list writes its diagnostics to stderr, so an
        // unresolvable commit leaves stdout empty exactly as a clean no-match does.
        return !result.stdoutText().isBlank();
    }

    /**
     * The full commit message — subject and body — of one commit, as the trailers a reader parses
     * out of it need (FR13 of harden-task-branch-contract). Empty when the commit does not resolve,
     * so an unreadable tip is a missing message rather than a thrown failure.
     */
    public Optional<String> commitMessage(ObjectId commit) {
        GitExec.Result result = exec.run(List.of("log", "-1", "--format=%B", commit.hex()));
        return result.exitCode() == 0 ? Optional.of(result.stdoutText()) : Optional.empty();
    }

    /**
     * Builds a commit from {@code request} and advances its ref. Throws {@link StaleTipException} if
     * the ref's compare-and-swap precondition does not hold (the branch moved concurrently), and the
     * refusal of {@link #ref} if the ref could not be read.
     */
    public ObjectId commit(CommitRequest request) {
        return commitBuilder.build(request, ref(request.ref()).orElse(null));
    }
}
