package com.github.oinsio.gnomish.adapter.law;

import com.github.oinsio.gnomish.app.LawBinding;
import com.github.oinsio.gnomish.app.UsageException;
import com.github.oinsio.gnomish.gitobjects.GitObjects;
import com.github.oinsio.gnomish.gitobjects.GitObjectsException;
import com.github.oinsio.gnomish.gitobjects.MissingRepositoryException;
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The one place a {@link LawBinding} — the use-case layer's medium-blind statement of which tree
 * an invocation's law lives in — becomes a {@link LawSource} (design D12 of
 * add-base-ref-resolution). The binding owns the law root and the repository; this factory only
 * picks the realization and peels the binding's revision to a commit: the layer above states which
 * law it wants, this one knows how to open it.
 *
 * <p><b>The revision is peeled once, and the pin is the peeled id.</b> The commit is handed back
 * beside the source as a typed {@link ObjectId} that the external-check pin guard compares against
 * as is — it does no {@code rev-parse} of its own — so the frozen law and the pin name the same
 * SHA by construction. The pre-D12 {@code "HEAD"} pin could not give that guarantee: law and pin
 * then resolved the clone's checkout independently, and a checkout moving between the two reads
 * made the guard compare an attempt against law the run never froze.
 *
 * <p>Implements FR11, M5 of add-base-ref-resolution; FR12 of fix-torn-pair-read.
 */
public final class LawSources {

    private static final Logger log = LoggerFactory.getLogger(LawSources.class);

    private LawSources() {}

    /**
     * One invocation's opened law: where its files are read from, and the commit the pin guard
     * compares an attempt's pinned definition files against.
     *
     * @param source the opened realization for the binding's medium
     * @param lawCommit the peeled law commit — the revision's own commit where one was bound, the
     *     checkout's commit under a working-tree binding; {@code null} only when a working-tree
     *     binding's root has no commit checked out (an in-place workspace that is no repository, a
     *     repository with no commit, a deleted branch), in which case the pin guard degrades
     *     fail-closed
     */
    public record BoundLaw(LawSource source, @Nullable ObjectId lawCommit) {}

    /**
     * Opens the law {@code binding} names.
     *
     * <p>A ref binding is read through {@link GitObjects#ref}, so a missing ref and a ref git could
     * not read stay apart: the first is the refusal of a base that resolves to no commit, the second
     * is git's own (design D11 of fix-torn-pair-read). The revision {@code HEAD} is read the same way.
     *
     * <p>Implements FR11 of add-base-ref-resolution; FR12 of fix-torn-pair-read.
     *
     * @param binding which repository and tree this invocation's law is bound to
     * @param gitObjects the bare-object reader of the binding's repository: a revision binding
     *     and a ref binding read their law through it, a working-tree binding only reads the checked-out
     *     commit for the pin
     * @return the opened source and the peeled law commit; never null
     * @throws UsageException when the binding names a revision or a ref that resolves to no commit
     * @throws GitObjectsException when git could not read the ref a ref binding names, the checkout of a
     *     working-tree binding, or {@code HEAD} given as a revision
     */
    public static BoundLaw open(LawBinding binding, GitObjects gitObjects) {
        return switch (binding) {
            case LawBinding.WorkingTree workingTree ->
                new BoundLaw(new WorkingTreeLawSource(workingTree.lawRoot()), checkoutOf(gitObjects));
            case LawBinding.AtRevision(var ignoredRoot, String revision) ->
                peeled(revision, commitOf(revision, gitObjects), gitObjects);
            case LawBinding.AtRef(var ignoredRoot, String refName) ->
                peeled(refName, gitObjects.ref(refName), gitObjects);
            case LawBinding.AtCommit atCommit -> boundAt(atCommit.commit(), gitObjects);
        };
    }

    /**
     * The bare-object reader of the repository at {@code repositoryRoot} — the one spelling of
     * "where a binding's git objects live", shared by every opener of a binding so the run's law and
     * the per-task definition read the same object store.
     *
     * @param repositoryRoot the repository root a {@link LawBinding} carries; never null
     * @return the reader over that repository's {@code .git}; never null
     */
    public static GitObjects gitObjectsOf(Path repositoryRoot) {
        return GitObjects.open(
                repositoryRoot.resolve(".git"), Path.of(Objects.requireNonNull(System.getProperty("java.io.tmpdir"))));
    }

    /**
     * The commit a revision names. {@code HEAD}, which a manual run without {@code --base} records as its
     * base, is read by {@link GitObjects#head}: with its branch gone, {@code git rev-parse HEAD} answers
     * the commit of a tag called {@code HEAD} (design D11 of fix-torn-pair-read). Everything else is an
     * operator's revision or a commit id, and git resolves it.
     */
    private static Optional<ObjectId> commitOf(String revision, GitObjects gitObjects) {
        return GitObjects.HEAD.equals(revision) ? gitObjects.head() : gitObjects.resolveRef(revision);
    }

    /** The git-objects realization at the commit {@code named} peeled to, with that commit as the pin. */
    private static BoundLaw peeled(String named, Optional<ObjectId> commit, GitObjects gitObjects) {
        ObjectId lawCommit = commit.orElseThrow(() -> new UsageException("cannot bind the pipeline law: '" + named
                + "' resolves to no commit in the factory clone — the law of a task is read from its"
                + " base's own commit, never from the clone's working tree"));
        return boundAt(lawCommit, gitObjects);
    }

    /**
     * The git-objects realization at an already-peeled commit: no {@code rev-parse} runs, because
     * the one peel that established this commit has already happened (design D12, revised
     * 2026-09-10). This is what keeps re-opening the law of a bound task a lookup rather than a
     * second resolution that a moved ref could answer differently.
     */
    private static BoundLaw boundAt(ObjectId lawCommit, GitObjects gitObjects) {
        return new BoundLaw(new GitObjectsLawSource(gitObjects, lawCommit, LawBinding.LAW_ROOT), lawCommit);
    }

    /**
     * The checkout's commit under a working-tree binding — the pin of a manual run without {@code
     * --base} — or {@code null} where no commit is checked out: the in-place mode's workspace need not
     * be a repository, and a repository need not have a commit. That is the expected outcome being
     * classified, not a fault, so it is noted at DEBUG and the pin guard is left to refuse a pinned
     * check on its own. A repository git cannot read is refused as {@link GitObjects#head} refuses it,
     * since every reader of the {@code null} reports that there is no checkout (design D11 of
     * fix-torn-pair-read).
     */
    private static @Nullable ObjectId checkoutOf(GitObjects gitObjects) {
        Optional<ObjectId> commit = checkedOut(gitObjects);
        if (commit.isEmpty()) {
            log.debug("working-tree law binding resolves no checkout; the external-check pin has no commit");
        }
        return commit.orElse(null);
    }

    private static Optional<ObjectId> checkedOut(GitObjects gitObjects) {
        try {
            return gitObjects.head();
        } catch (MissingRepositoryException noRepository) {
            // throwable-not-subject: a workspace without a repository is the classified outcome; the
            //     caller notes it, and the pin guard reports the missing commit at its point of use.
            return Optional.empty();
        }
    }
}
