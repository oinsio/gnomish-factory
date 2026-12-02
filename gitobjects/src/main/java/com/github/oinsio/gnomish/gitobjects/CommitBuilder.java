package com.github.oinsio.gnomish.gitobjects;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The plumbing chain behind {@link GitObjects#commit}: verify the compare-and-swap precondition,
 * read the parent tree (or the request's own starting tree) into a private temporary index, apply the tree edits, {@code write-tree} +
 * {@code commit-tree}, then advance the ref with git's atomic {@code update-ref} (design D19) —
 * together with the request's {@code alongside} ref, each under its own expected value, in one
 * {@code update-ref --stdin} transaction (design D13 of tighten-spec-contract, amended 2026-10-13;
 * design D23 of harden-verification-integrity). The
 * temp index is the only disk artifact and is removed in a {@code finally} — no working copy, no
 * checkout, no hooks.
 *
 * <p>{@code tempDir} must be absolute: the index reaches git as {@code GIT_INDEX_FILE}, which git
 * resolves against its own working directory — the git dir, not the factory's (design D10 of
 * fix-operator-blockers).
 *
 * <p>Implements FR25 of add-sandbox-core; FR13 of fix-operator-blockers.
 */
final class CommitBuilder {

    private final GitExec exec;
    private final Path tempDir;

    /**
     * @throws IllegalArgumentException naming {@code tempDir} if it is not absolute (FR13 of
     *     fix-operator-blockers)
     */
    CommitBuilder(GitExec exec, Path tempDir) {
        if (!tempDir.isAbsolute()) {
            throw new IllegalArgumentException("temporary index directory must be an absolute path: " + tempDir);
        }
        this.exec = exec;
        this.tempDir = tempDir;
    }

    ObjectId build(CommitRequest request, @Nullable ObjectId currentTip) {
        checkPrecondition(request, currentTip);
        Path index = allocateIndex();
        try {
            Map<String, String> indexEnv = Map.of("GIT_INDEX_FILE", index.toString());
            String start = request.tree().orElse(request.parent()).hex();
            check(exec.run(List.of("read-tree", start), null, indexEnv, -1), "read-tree");
            int oidLength = request.parent().hex().length();
            for (TreeEdit edit : request.edits()) {
                applyEdit(edit, indexEnv, oidLength);
            }
            ObjectId tree = objectId(exec.run(List.of("write-tree"), null, indexEnv, -1), "write-tree");
            ObjectId newCommit = commitTree(tree, request);
            advanceRef(request, newCommit.hex());
            return newCommit;
        } finally {
            deleteQuietly(index);
        }
    }

    private static void checkPrecondition(CommitRequest request, @Nullable ObjectId currentTip) {
        if (request.expectedTip().isPresent()) {
            if (!request.expectedTip().get().equals(currentTip)) {
                throw new StaleTipException("ref " + request.ref() + " expected "
                        + request.expectedTip().get().hex() + " but is "
                        + (currentTip == null ? "absent" : currentTip.hex()));
            }
        } else if (currentTip != null) {
            throw new StaleTipException("ref " + request.ref() + " already exists at " + currentTip.hex());
        }
    }

    private void applyEdit(TreeEdit edit, Map<String, String> indexEnv, int oidLength) {
        switch (edit) {
            case TreeEdit.PutFile put -> {
                ObjectId blob = objectId(
                        exec.run(List.of("hash-object", "-w", "--stdin"), put.content(), indexEnv, -1), "hash-object");
                check(
                        exec.run(
                                List.of("update-index", "--add", "--cacheinfo", "100644", blob.hex(), put.path()),
                                null,
                                indexEnv,
                                -1),
                        "update-index");
            }
            case TreeEdit.DeletePath delete -> deletePath(delete.path(), indexEnv, oidLength);
        }
    }

    private void deletePath(String path, Map<String, String> indexEnv, int oidLength) {
        GitExec.Result listing = exec.run(List.of("ls-files", "--cached", "-z", "--", path), null, indexEnv, -1);
        check(listing, "ls-files");
        StringBuilder info = new StringBuilder();
        String zeroOid = "0".repeat(oidLength);
        for (String entry : listing.stdoutText().split("\u0000", -1)) {
            if (!entry.isEmpty()) {
                info.append("0 ").append(zeroOid).append('\t').append(entry).append('\n');
            }
        }
        if (info.isEmpty()) {
            return;
        }
        check(
                exec.run(
                        List.of("update-index", "--index-info"),
                        info.toString().getBytes(StandardCharsets.UTF_8),
                        indexEnv,
                        -1),
                "update-index --index-info");
    }

    private ObjectId commitTree(ObjectId tree, CommitRequest request) {
        CommitMetadata meta = request.metadata();
        Map<String, String> env = new HashMap<>();
        env.put("GIT_AUTHOR_NAME", meta.author().name());
        env.put("GIT_AUTHOR_EMAIL", meta.author().email());
        env.put("GIT_AUTHOR_DATE", CommitMetadata.gitDate(meta.authorTime()));
        env.put("GIT_COMMITTER_NAME", meta.committer().name());
        env.put("GIT_COMMITTER_EMAIL", meta.committer().email());
        env.put("GIT_COMMITTER_DATE", CommitMetadata.gitDate(meta.committerTime()));
        byte[] message = meta.message().getBytes(StandardCharsets.UTF_8);
        List<String> argv =
                List.of("commit-tree", tree.hex(), "-p", request.parent().hex());
        return objectId(exec.run(argv, message, env, -1), "commit-tree");
    }

    private void advanceRef(CommitRequest request, String newCommit) {
        GitExec.Result result =
                exec.run(List.of("update-ref", "--stdin"), transaction(request, newCommit), Map.of(), -1);
        if (result.exitCode() != 0) {
            throw new StaleTipException("update-ref " + request.ref() + " with "
                    + request.alongside().ref() + " rejected (a ref moved concurrently): "
                    + result.stderr().strip());
        }
    }

    /**
     * The one ref transaction that moves {@code ref} and the {@code alongside} ref, each under its
     * own compare-and-swap (design D23 of harden-verification-integrity): {@code create} for a ref
     * that must not exist yet, {@code update} against the expected value otherwise. {@code prepare}
     * locks both refs and checks every precondition before {@code commit} writes either, so a
     * refused precondition moves nothing.
     */
    private static byte[] transaction(CommitRequest request, String newCommit) {
        CommitRequest.Alongside alongside = request.alongside();
        String script = "start\n" + line(request.ref(), newCommit, request.expectedTip()) + "\n"
                + line(alongside.ref(), newCommit, alongside.expected()) + "\nprepare\ncommit\n";
        return script.getBytes(StandardCharsets.UTF_8);
    }

    private static String line(String ref, String newCommit, Optional<ObjectId> expected) {
        return expected.map(old -> "update " + ref + " " + newCommit + " " + old.hex())
                .orElse("create " + ref + " " + newCommit);
    }

    private Path allocateIndex() {
        try {
            Path index = Files.createTempFile(tempDir, "gnomish-index-", ".idx");
            Files.delete(index);
            return index;
        } catch (IOException e) {
            throw new GitObjectsException("could not allocate temp index in " + tempDir, e);
        }
    }

    private static void deleteQuietly(Path index) {
        try {
            Files.deleteIfExists(index);
        } catch (IOException ignored) {
            // Best effort: a leftover temp index in the factory-private dir is harmless.
        }
    }

    private static void check(GitExec.Result result, String what) {
        if (result.exitCode() != 0) {
            throw new GitObjectsException(
                    "git " + what + " failed: " + result.stderr().strip());
        }
    }

    /** The id {@code what} printed, refused unless whole (FR17, D15); {@link GitObjects} too. */
    static ObjectId objectId(GitExec.Result result, String what) {
        check(result, what);
        try {
            return ObjectId.of(result.stdoutText());
        } catch (IllegalArgumentException malformed) {
            throw new GitObjectsException("git " + what + " exited 0 without printing a full object id", malformed);
        }
    }
}
