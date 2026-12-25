package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.FactoryRegisterRead.RegisterReading;
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException;
import com.github.oinsio.gnomish.app.port.git.GitSalvageFailedException;
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource;
import com.github.oinsio.gnomish.gitobjects.GitObjects;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import java.time.InstantSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The one owner of a box's salvage reaching the task branch (design D21 of
 * harden-verification-integrity): a box proposes content, the factory writes the salvage commit, and
 * no commit made in a box enters the branch. The box's {@code HEAD}, harvested to the quarantine,
 * owes nothing when the branch contains it or a salvage commit above its base names it by the
 * trailer — dirt decides nothing, so a pass killed before the landing is finished by the next one.
 * Otherwise {@code base..HEAD} is judged for path ownership ({@link GnomeRangeInspection}), merged
 * three-way onto the tip ({@link SalvageMerge}), and written as the salvage commit ({@link
 * SalvageCommit}): its factory-owned paths held to the tip's, the tip its only parent, the epoch and a
 * trailer naming the {@code HEAD}, landed through the pair's owner under both expected values. A conflict is a <b>superseded</b> box:
 * one WARN, nothing admitted, nothing thrown; the box is kept until its retention age.
 *
 * <p>Across processes ({@code lock-scope.md}, "Writers from different processes"): the fetch and the
 * merge write objects only; the ref transaction is the first and only lock two importers share, and
 * the loser reads again, where the winner's trailer makes it owe nothing ({@code SalvageImportRaceSpec}).
 * Each pass reads the pair once ({@link WriteReading#begin}; design D22 of the same change): the
 * salvage lands only on a tip at or above its register, and judges the whole range above the register
 * as a gnome range first ({@link JudgedRange}) — a tip above the register is this box's mid-round
 * work, which the salvage stands on rather than drops; a pair diverged or with no register takes
 * nothing, and the failure names it.
 *
 * <p>Implements FR9, FR17, FR18, NFR-R6 of harden-verification-integrity; FR8, FR12 of
 * fix-torn-pair-read; NFR-R2 of fix-envelope-medium.
 */
public final class SalvageImport {

    private static final Logger log = LoggerFactory.getLogger(SalvageImport.class);

    // A lost compare-and-swap means another importer landed, so the next pass owes nothing.
    private static final int PASSES = 3;

    private final GitRunner runner;
    private final Path cloneDir;
    private final GnomeRangeInspection inspection;
    private final SalvageMerge merge;
    private final SalvageCommit commit;

    /**
     * @param runner the git subprocess seam
     * @param cloneDir the factory clone the box's {@code HEAD} was harvested into
     * @param gitObjects the bare-object facade over the clone, the salvage commit is built through
     * @param epochs the tenure the salvage commit is stamped with
     * @param clock the time the salvage commit carries
     */
    public SalvageImport(
            GitRunner runner, Path cloneDir, GitObjects gitObjects, ClaimEpochSource epochs, InstantSource clock) {
        this.runner = runner;
        this.cloneDir = cloneDir;
        this.inspection = new GnomeRangeInspection(runner, cloneDir);
        this.merge = new SalvageMerge(runner, cloneDir);
        this.commit = new SalvageCommit(runner, cloneDir, new PairCommitWrite(gitObjects), epochs, clock);
    }

    /**
     * Imports the box {@code HEAD} the last harvest of {@code taskId} put in its quarantine.
     *
     * @param taskId the task whose branch and register may move
     * @return landed, owed nothing, or superseded
     * @throws RoundBoundaryViolationException if the box's range changed a factory-owned path, or the
     *     merge would change one
     * @throws RoundBoundaryViolationException also if a commit of the range above the register breaks
     *     the gnome range rule (design D22 rule 2, D26); neither ref moves
     * @throws GitSalvageFailedException if git could not answer, the branch kept moving, or the pair
     *     is not at or above its register — the failure names the pair it read, and neither ref moves
     * @throws BranchTipUnavailableException if the reading of the pair was cut off, on any pass. No
     *     further pass is made, because a read that was cut off established nothing and is no lost
     *     compare-and-swap ({@link WriteReading})
     */
    SalvageOutcome importHarvested(String taskId) {
        String quarantine = FactoryRegisterRefs.quarantine(taskId).name();
        String head = VerifiedTip.existing(quarantine, new RefLookup(runner).id(cloneDir, quarantine));
        for (int pass = 1; pass <= PASSES; pass++) {
            // One reading of the pair per pass (design D22 rule 3): the tip the salvage stands on and
            // the register it moves forward from, never a rev-parse of the branch of its own.
            RegisterReading reading = read(taskId);
            String tip = reading.tip();
            JudgedRange judged = judged(taskId, reading);
            if (runner.run(cloneDir, "merge-base", "--is-ancestor", head, tip).succeeded()) {
                return SalvageOutcome.OWED_NOTHING;
            }
            String base = mergeBase(taskId, head, tip);
            if (commit.names(taskId, head, base, tip)) {
                return SalvageOutcome.OWED_NOTHING;
            }
            switch (inspection.paths(base, head, PathPermit.decisionsSubtree())) {
                case RangeVerdict.Violated violated ->
                    throw new RoundBoundaryViolationException(taskId, violated.reason());
                case RangeVerdict.CannotVerify cannot -> throw failed(taskId, "salvage range", cannot.evidence());
                case RangeVerdict.Clean ignored -> {}
            }
            switch (merge.merge(base, tip, head)) {
                case SalvageMerge.Result.Failed failed -> throw failed(taskId, "salvage merge", failed.evidence());
                case SalvageMerge.Result.Conflicted conflicted -> {
                    log.warn(
                            OperatorEvent.SALVAGE_SUPERSEDED.head()
                                    + "salvage superseded for taskId={}: the box at {} (held at {}) changed paths the"
                                    + " branch changed since; nothing of it is admitted, the box is kept until its"
                                    + " retention age, and the resume continues from the branch: paths={}",
                            taskId,
                            head,
                            quarantine,
                            conflicted.paths().forLog());
                    return SalvageOutcome.SUPERSEDED;
                }
                case SalvageMerge.Result.Merged merged -> {
                    if (commit.landed(taskId, head, reading, judged, merged.tree())) {
                        return SalvageOutcome.LANDED;
                    }
                }
            }
        }
        throw failed(
                taskId,
                "salvage landing",
                UntrustedText.factory("the branch moved under every one of " + PASSES + " passes"));
    }

    /**
     * The judgement of the range above the register the salvage commit closes (design D22 rule 2,
     * D26): a pair that is not at or above its register takes no salvage, and neither ref moves.
     */
    private JudgedRange judged(String taskId, RegisterReading reading) {
        return switch (JudgedRange.over(inspection, reading)) {
            case JudgedRange.Judgement.Passed passed -> passed.range();
            case JudgedRange.Judgement.Violated violated ->
                throw new RoundBoundaryViolationException(taskId, violated.reason());
            case JudgedRange.Judgement.CannotVerify cannot ->
                throw failed(taskId, "range above the register", cannot.evidence());
            case JudgedRange.Judgement.Unlandable unlandable ->
                throw failed(taskId, "the pair takes no salvage", unlandable.pair());
        };
    }

    /** One reading of the pair, by the rule every write of the factory begins with (design D7 of fix-torn-pair-read). */
    private RegisterReading read(String taskId) {
        return WriteReading.begin(
                runner, cloneDir, taskId, (step, unread) -> GitSalvageFailedException.unread(taskId, step, unread));
    }

    private String mergeBase(String taskId, String head, String tip) {
        GitCommandResult result = runner.run(cloneDir, "merge-base", head, tip);
        if (!result.succeeded()) {
            throw failed(taskId, "merge base", result.cannotVerifyDetail());
        }
        return VerifiedTip.shaped("merge base", "merge-base", result);
    }

    static GitSalvageFailedException failed(String taskId, String what, UntrustedText evidence) {
        return new GitSalvageFailedException(taskId, what, evidence);
    }
}
