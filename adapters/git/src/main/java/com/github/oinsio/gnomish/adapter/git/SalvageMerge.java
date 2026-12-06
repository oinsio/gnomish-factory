package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.subprocess.Termination;
import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import java.util.List;

/**
 * The three-way merge of a box's content onto the register, in the factory clone with no working
 * copy and no index (design D21 of harden-verification-integrity, step 4): {@code git merge-tree
 * --write-tree --merge-base=<base> <register> <box HEAD>}, which writes the merged tree's objects
 * and takes no lock. The one production file that spells {@code merge-tree}
 * ({@code SalvageImportBoundarySpec}).
 *
 * <p>Attributes are ignored: the merge runs with {@code --attr-source} naming the empty tree, so no
 * {@code .gitattributes} selects a merge driver. Measured on the git floor ({@code
 * SalvageMergeAttributesSpec}): without it the merge reads the attributes of the factory clone's
 * own working tree — a {@code merge=union} there joins two edits of one line into a clean result —
 * and with it the same merge is a conflict; the attributes in the merged trees are read by neither
 * form.
 *
 * <p>Implements FR17, NFR-R6 of harden-verification-integrity.
 */
@UntrustedParser
final class SalvageMerge {

    /** What the merge came to. */
    sealed interface Result {

        /** The merge joined both sides; {@code tree} is the result, an object in the clone. */
        record Merged(String tree) implements Result {}

        /** Both sides changed {@code paths}; nothing was merged. */
        record Conflicted(UntrustedText paths) implements Result {}

        /** Git produced no answer; {@code evidence} says why. */
        record Failed(UntrustedText evidence) implements Result {}
    }

    private final GitRunner runner;
    private final Path cloneDir;

    /**
     * @param runner the git subprocess seam
     * @param cloneDir the factory clone, holding the register and the box's harvested {@code HEAD}
     */
    SalvageMerge(GitRunner runner, Path cloneDir) {
        this.runner = runner;
        this.cloneDir = cloneDir;
    }

    /**
     * Merges {@code head} onto {@code register} from {@code base}.
     *
     * @param base the merge base of the two
     * @param register the branch's side: the register
     * @param head the box's side: its harvested {@code HEAD}
     * @return the merged tree, the conflicted paths, or why git gave no answer
     */
    Result merge(String base, String register, String head) {
        GitCommandResult empty = runner.run(cloneDir, "hash-object", "-t", "tree", "/dev/null");
        if (!empty.succeeded()) {
            return new Result.Failed(empty.cannotVerifyDetail());
        }
        // @UntrustedParser warrant (design D11 of type-untrusted-text): git's own object id of the
        //     empty tree, handed back to git as an argument; the merge's first line is the merged
        //     tree's id, handed to the commit builder, which refuses anything but a full id; the
        //     conflicted paths go back into a carrier and leave only through the log exit.
        String emptyTree = empty.stdout().forParsing().strip();
        GitCommandResult merged = runner.run(
                cloneDir,
                "--attr-source=" + emptyTree,
                "merge-tree",
                "--write-tree",
                "--name-only",
                "--no-messages",
                "--merge-base=" + base,
                register,
                head);
        boolean answered = merged.termination() == Termination.EXITED && merged.exitCode() <= 1;
        if (!answered) {
            return new Result.Failed(merged.cannotVerifyDetail());
        }
        List<String> lines = merged.stdout().forParsing().lines().toList();
        if (merged.exitCode() == 0) {
            return new Result.Merged(lines.getFirst().strip());
        }
        List<String> paths = lines.stream().skip(1).distinct().toList();
        return new Result.Conflicted(UntrustedText.subprocess(String.join(", ", paths)));
    }
}
