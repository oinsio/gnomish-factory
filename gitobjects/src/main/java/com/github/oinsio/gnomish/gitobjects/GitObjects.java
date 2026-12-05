package com.github.oinsio.gnomish.gitobjects;

import com.github.oinsio.gnomish.subprocess.ProcessLaunch;
import com.github.oinsio.gnomish.subprocess.ProcessSupervisor;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Facade for reading and writing git objects over a bare repository — no working copy, no checkout,
 * no hooks (design D19). {@link #resolveRef} peels a ref to its commit, {@link #readBlob} reads a
 * file's bytes at a commit under a size cap, {@link #historyContains} asks whether a message is
 * reachable, and {@link #commit} builds a plumbing commit and
 * advances a ref with an atomic compare-and-swap. Deterministic by construction: the caller supplies
 * all commit metadata, so fixed inputs yield a fixed commit id.
 *
 * <p>It works over any {@code .git} — a factory clone a container run reads harvested refs into,
 * and the host clone a host-mode task branch lives in alike. Nothing in it is container-specific:
 * it needs a git dir and a temp dir for its private indexes, never a worktree, a box or the
 * worktree's index lock, which is why the cleanup commit of both media is written through it
 * (design D8 of fix-terminal-receipt-convergence).
 *
 * <p>Implements FR25 of add-sandbox-core.
 */
public final class GitObjects {

    /**
     * The revision naming a repository's checked-out commit. Spelled once here, in the module that
     * owns git's own vocabulary, so no law-source or pin wiring above has to write the literal
     * (design D12 of add-base-ref-resolution): a caller that means "whatever this clone happens to
     * be checked out at" says so by name, and a caller that means one particular commit passes that
     * commit's id instead.
     */
    public static final String HEAD = "HEAD";

    private final GitExec exec;
    private final CommitBuilder commitBuilder;

    private GitObjects(GitExec exec, Path tempDir) {
        this.exec = exec;
        this.commitBuilder = new CommitBuilder(exec, tempDir);
    }

    /** Opens the library against a factory-owned git dir, using {@code tempDir} for private indexes. */
    public static GitObjects open(Path gitDir, Path tempDir) {
        return open(gitDir, tempDir, "git");
    }

    /** Test seam: as {@link #open(Path, Path)} but with an explicit git binary. */
    public static GitObjects open(Path gitDir, Path tempDir, String gitBinary) {
        // The library's short path supplies the subprocess module's one production launch and a
        // default supervisor — Local Defaults of a leaf with no second production form (design D16
        // as amended of fix-terminal-receipt-convergence); a spec hands a fake launch to GitExec.
        return new GitObjects(
                new GitExec(gitDir, gitBinary, new ProcessSupervisor(), ProcessLaunch.grouped()), tempDir);
    }

    /**
     * Resolves {@code ref} to the commit it points at, or empty if the ref does not exist; a
     * {@link GitObjectsException} when git exited zero without printing one full object id.
     *
     * <p>{@code --end-of-options} — not {@code --}, which in {@code rev-parse} starts a
     * <em>pathspec</em> and would make every revision unresolvable — so a caller-supplied name is
     * read as a revision even when it begins with {@code -}, instead of being run as an option.
     */
    public Optional<ObjectId> resolveRef(String ref) {
        GitExec.Result result =
                exec.run(List.of("rev-parse", "--verify", "--quiet", "--end-of-options", ref + "^{commit}"));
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
     * @param commit the commit whose tree is read
     * @param path the repository-relative directory path; validated by {@link TreePaths}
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
     * @param commit the commit to walk back from
     * @param messageFragment the literal text to look for in each commit message; never blank
     * @return {@code true} when at least one reachable commit carries the fragment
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
     *
     * @param commit the commit whose message is read
     * @return the raw message, or empty when the commit does not resolve
     */
    public Optional<String> commitMessage(ObjectId commit) {
        GitExec.Result result = exec.run(List.of("log", "-1", "--format=%B", commit.hex()));
        return result.exitCode() == 0 ? Optional.of(result.stdoutText()) : Optional.empty();
    }

    /**
     * Builds a commit from {@code request} and advances its ref. Throws {@link StaleTipException} if
     * the ref's compare-and-swap precondition does not hold (the branch moved concurrently).
     */
    public ObjectId commit(CommitRequest request) {
        return commitBuilder.build(request, resolveRef(request.ref()).orElse(null));
    }
}
