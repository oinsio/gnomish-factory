package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.FactoryRegisterRead.RegisterReading;
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException;
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.domain.branch.TipRelation;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Where a branch tip stands relative to its task's register, asked about two commits that are
 * already known (design D1, D8 of fix-torn-pair-read). It reads no ref, so the answer is about that
 * pair whatever the clone's refs name by now. {@link FactoryRegisterRead} is the one caller: it
 * brings the two ids of its own {@code show-ref}, or those of a location observed at origin.
 *
 * <p>Implements FR13 of tighten-spec-contract; FR1, FR2, FR9 of fix-torn-pair-read.
 */
// Not a record: a behavior-bearing reader over the git seam, like its siblings in this package.
@SuppressWarnings("ClassCanBeRecord")
final class PairRelation {

    private final GitRunner runner;

    PairRelation(GitRunner runner) {
        this.runner = runner;
    }

    /**
     * The reading of one known pair.
     *
     * @param repo the clone that holds both commits
     * @param taskId the tracker's original taskId, or its branch's core string
     * @param tip the branch tip
     * @param registered the registered commit, or empty when the task has no register
     * @return the pair with the tip's relation to the register
     * @throws BranchTipUnavailableException if a question about the pair did not run to its own exit
     */
    RegisterReading of(Path repo, String taskId, String tip, Optional<RegisteredCommit> registered) {
        TipRelation relation = registered
                .map(commit -> against(repo, commit.id(), tip))
                .orElseGet(() -> withoutRegister(repo, taskId, tip));
        return new RegisterReading(tip, registered, relation);
    }

    private TipRelation against(Path repo, String register, String tip) {
        if (register.equals(tip)) {
            return new TipRelation.AtRegister();
        }
        // Exit 0 is git's "ancestor". Any other exit, also for an object this clone cannot walk,
        // means the tip is not above the register: the branch is quarantined rather than read.
        boolean above = GitReadGate.answered(
                                register, "merge-base", runner.run(repo, "merge-base", "--is-ancestor", register, tip))
                        .exitCode()
                == 0;
        return above ? new TipRelation.AboveRegister(register, tip) : new TipRelation.Diverged(register, tip);
    }

    private TipRelation withoutRegister(Path repo, String taskId, String tip) {
        boolean carries = GitReadGate.answered(
                                tip, "cat-file", runner.run(repo, "cat-file", "-e", tip + ":" + EnvelopePaths.DIR_NAME))
                        .exitCode()
                == 0;
        return new TipRelation.NoRegister(FactoryRegisterRefs.of(taskId).name(), tip, carries);
    }
}
