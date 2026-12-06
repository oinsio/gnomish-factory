package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.gitobjects.ObjectId;
import java.nio.file.Path;
import org.jspecify.annotations.Nullable;

/**
 * The law binding of a manual {@code gnomish run} in git mode (design D12 of
 * add-base-ref-resolution), host and container alike: with {@code --base} the law is read from
 * that ref's own commit out of git objects — offline, no fetch — and without it the clone's
 * working tree stays the law, so a pipeline author's uncommitted {@code .gnomish/} edit is still
 * what runs (FR8, UX3).
 *
 * <p>Selection is by fact, not by mode: the same rule that sends {@code take} and {@code serve} to
 * a law commit sends a based manual run there too, and only the un-based manual run — which
 * resolved no ref at all — keeps the working tree.
 *
 * <p><b>The law is bound before the branch is created</b> (FR15, D12 revised 2026-09-10): {@link
 * #bind} opens the run's law once and hands it back with its commit, which is the branch's start
 * point as well as the law's; the run describes and assembles with the same opened law, so the
 * base name is peeled once per run (design D8 as amended 2026-12-04 of
 * harden-verification-integrity). The manual tier thereby obeys the "a base name never reaches the
 * repository port" rule with no fetch of its own — the peel is a local read.
 *
 * <p>Implements FR8, FR11, FR15 of add-base-ref-resolution; FR1 of harden-verification-integrity.
 */
final class ManualRunLawBinding {

    private ManualRunLawBinding() {}

    /**
     * One manual run's opened law, and the commit it was peeled to — the same commit the task branch
     * starts from, never null here.
     *
     * @param law the run's opened law, the one the run describes and assembles with
     * @param lawCommit the commit that law peeled to
     */
    record Bound(OpenedLaw law, ObjectId lawCommit) {}

    /**
     * Binds one manual run's law and opens it, refusing rather than falling back to a name.
     *
     * <p>Implements FR8, FR11, FR15 of add-base-ref-resolution.
     *
     * @param assembly the run assembly that owns the opening; never null
     * @param cloneDir the {@code --dir} project clone
     * @param base the {@code --base} override, or {@code null} for the clone's current state
     * @return the opened law and its law commit; never null
     * @throws UsageException when {@code cloneDir} is no git repository, so a working-tree binding
     *     resolves no checkout to start a task branch from
     */
    static Bound bind(RunAssembly assembly, Path cloneDir, @Nullable String base) {
        OpenedLaw law = assembly.openLaw(of(cloneDir, base));
        ObjectId lawCommit = law.lawCommit();
        if (lawCommit == null) {
            throw new UsageException("cannot start a git-mode task in " + cloneDir + ": it is not a git repository"
                    + " with a checked-out commit, so there is no commit to start the task branch from. Run"
                    + " 'gnomish run' against a clone, or use the in-place mode, which creates no branch.");
        }
        return new Bound(law, lawCommit);
    }

    /**
     * The binding for one manual run — the medium selection alone; {@link #bind} is the entry point,
     * so no caller holds an unpeeled manual binding.
     *
     * @param cloneDir the {@code --dir} project clone
     * @param base the {@code --base} override, or {@code null} for the clone's current state
     * @return the git-objects binding at {@code base}, or the clone's working tree; never null
     */
    private static LawBinding of(Path cloneDir, @Nullable String base) {
        return base == null ? LawBinding.workingTree(cloneDir) : LawBinding.atRevision(cloneDir, base);
    }
}
