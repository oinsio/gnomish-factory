package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.BranchLocation;
import com.github.oinsio.gnomish.domain.branch.TipRelation;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Reads a task branch at its registered commit, in a clone — the medium {@code status}, take
 * routing and the denial restore use, where no worktree exists and none should be created. The
 * register is read once, when the source is made: every fact this source answers
 * comes from that one registered commit, and the located ref contributes its relation to it alone.
 *
 * <p>Implements FR1 of harden-task-branch-contract; FR13, NFR-S2 of tighten-spec-contract;
 * FR9 of fix-torn-pair-read.
 */
public final class RefTipSource implements BranchTipSource {

    private final Optional<GitShowTip> registered;
    private final TipRelation relation;

    private RefTipSource(Optional<GitShowTip> registered, TipRelation relation) {
        this.registered = registered;
        this.relation = relation;
    }

    /**
     * The source of one task branch: the task's register read against the located tip.
     *
     * @param runner the git subprocess runner this read shares with the rest of the run
     * @param cloneDir the clone to read in
     * @param taskId the tracker's original taskId, or its branch's core string
     * @param tipRef the located branch ref: a local head, or the tracking ref of a location origin was
     *     not observed for
     * @return the source
     */
    public static RefTipSource at(GitRunner runner, Path cloneDir, String taskId, String tipRef) {
        return of(runner, cloneDir, new FactoryRegisterRead(runner).at(cloneDir, taskId, tipRef));
    }

    /**
     * The source of one task branch located only at origin and observed there: the pair the location
     * carries, with no ref of the clone read again (design D8 of fix-torn-pair-read).
     *
     * @param runner the git subprocess runner this read shares with the rest of the run
     * @param cloneDir the clone whose fetch observed the pair
     * @param taskId the tracker's original taskId
     * @param seen what the locate's fetch observed
     * @return the source
     */
    static RefTipSource observed(
            GitRunner runner, Path cloneDir, String taskId, BranchLocation.OriginRead.Observed seen) {
        return of(runner, cloneDir, new FactoryRegisterRead(runner).observed(cloneDir, taskId, seen));
    }

    /**
     * The source of a pair a caller already read, so a decision and the write it leads to stand on
     * one reading ({@code crash-consistency.md} item 14): the replica reconciler's foreign-range arm
     * classifies the reading its compare-and-swap then names ({@link ForeignRangeRetreat}).
     *
     * @param runner the git subprocess runner this read shares with the rest of the run
     * @param cloneDir the clone to read in
     * @param reading the pair, one reading ({@link FactoryRegisterRead#at})
     * @return the source
     */
    static RefTipSource of(GitRunner runner, Path cloneDir, FactoryRegisterRead.RegisterReading reading) {
        return new RefTipSource(
                reading.registered().map(commit -> new GitShowTip(runner, cloneDir, commit)), reading.relation());
    }

    @Override
    public Optional<UntrustedText> readAtRegister(String path) {
        return registered.flatMap(commit -> commit.readAtRegister(path));
    }

    @Override
    public boolean registeredCleanup() {
        return registered.map(GitShowTip::isCleanupCommit).orElse(false);
    }

    @Override
    public TipRelation tipRelation() {
        return relation;
    }
}
