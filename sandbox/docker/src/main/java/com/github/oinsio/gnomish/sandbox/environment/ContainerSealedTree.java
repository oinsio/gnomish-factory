package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.sandbox.LawDir;
import com.github.oinsio.gnomish.sandbox.SealedTree;
import com.github.oinsio.gnomish.subprocess.StdinSource;
import java.io.ByteArrayOutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

/**
 * The container adapter's sealed tree (design D1 of harden-verification-integrity): one exec running
 * as root writes the whole tree under {@link LawDir#NAME} of the box's scratch root and seals it —
 * every entry owned by root at mode 0555 — so the task user, whom every other exec runs as, can read
 * and execute the tree and write none of it.
 *
 * <p>The tree reaches the in-box shell as the exec's input, framed as two lines per file — the path,
 * then the content in base64 — and is never interpolated into the script: the directory travels as
 * the positional {@code $1}, every file path is a {@link SealedTree} path (relative, no line break,
 * no {@code ..}), and the shell writes relative to the directory it has entered. Root touches only
 * that directory: it removes what an earlier seal left there (a link is removed, never followed),
 * creates it afresh at mode 0700 — a {@code mkdir} that fails on anything planted between the two —
 * enters it, writes the files, and seals it by {@code .}, so a rename of the path while the exec runs
 * cannot redirect a write. A failed step fails the exec, and the seal throws.
 *
 * <p>Implements FR1, NFR-S1, NFR-R1 of harden-verification-integrity.
 */
final class ContainerSealedTree {

    // set -eu: any failed step ends the exec non-zero; the framing is read line by line.
    static final String SEAL_SCRIPT = """
            set -eu
            rm -rf -- "$1"
            mkdir -m 0700 -- "$1"
            cd -- "$1"
            while IFS= read -r path; do
              IFS= read -r content
              case "$path" in */*) mkdir -p -- "${path%/*}";; esac
              printf '%s' "$content" | base64 -d > "./$path"
            done
            chown -R 0:0 .
            chmod -R 0555 .
            """;

    private final InBoxExec exec;
    private final ContainerExecLaunches launches;
    private final String scratch;

    /**
     * @param exec the bounded exec the seal runs through
     * @param launches the box's one producer of exec launches; the seal takes its root launch
     * @param scratch the box's scratch root, the parent of the sealed directory
     */
    ContainerSealedTree(InBoxExec exec, ContainerExecLaunches launches, String scratch) {
        this.exec = exec;
        this.launches = launches;
        this.scratch = scratch;
    }

    /**
     * Writes and seals {@code tree}, replacing whatever an earlier seal left.
     *
     * @return the sealed directory; never null
     * @throws UncheckedIOException naming the directory and the in-box diagnostics, when the exec
     *     fails
     */
    LawDir seal(SealedTree tree) {
        String dir = scratch + "/" + LawDir.NAME;
        StdinSource input = StdinSource.of(framed(tree));
        String what = "in-box seal of " + dir;
        InBoxExec.Result result =
                exec.run(launches.asRoot(input, List.of("sh", "-c", SEAL_SCRIPT, "gnomish", dir)), input, what);
        if (result.code() != 0) {
            throw new UncheckedIOException(InBoxExec.failure(what, result));
        }
        return new LawDir(dir);
    }

    /** The tree as the script reads it: per file its path line, then its content in base64 on one line. */
    static byte[] framed(SealedTree tree) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Base64.Encoder encoder = Base64.getEncoder();
        for (String path : tree.paths()) {
            out.writeBytes((path + "\n").getBytes(StandardCharsets.UTF_8));
            out.writeBytes(encoder.encode(tree.content(path)));
            out.write('\n');
        }
        return out.toByteArray();
    }
}
