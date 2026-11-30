package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.GitSalvageFailedException;
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource;
import com.github.oinsio.gnomish.gitobjects.GitObjects;
import com.github.oinsio.gnomish.gitobjects.GitObjectsException;
import com.github.oinsio.gnomish.gitobjects.StaleTipException;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The one owner of a box's salvage reaching the task branch (design D21 of
 * harden-verification-integrity): a box proposes content, the factory writes the salvage commit, and
 * no commit made in a box enters the branch. The box's {@code HEAD}, harvested to the quarantine,
 * owes nothing when the branch contains it or a salvage commit above its base names it by the
 * trailer — dirt decides nothing, so a pass killed before the landing is finished by the next one.
 * Otherwise {@code base..HEAD} is judged for path ownership ({@link GnomeRangeInspection}), merged
 * three-way onto the tip ({@link SalvageMerge}), its factory-owned paths held to the tip's, and landed
 * through {@link RegisteredCommitWrite}: the tip its only parent, the epoch and a trailer naming the
 * {@code HEAD}, branch and register in one compare-and-swap. A conflict is a <b>superseded</b> box:
 * one WARN, nothing admitted, nothing thrown; the box is kept until its retention age.
 *
 * <p>Across processes ({@code lock-scope.md}, "Writers from different processes"): the fetch and the
 * merge write objects only; the ref transaction is the first and only lock two importers share, and
 * the loser reads again, where the winner's trailer makes it owe nothing ({@code SalvageImportRaceSpec}).
 * The parent is the tip, which the register names whenever the branch is closed; a tip above the
 * register is this box's mid-round work, which the salvage stands on rather than drops.
 *
 * <p>Implements FR9, FR17, NFR-R6 of harden-verification-integrity.
 */
@UntrustedParser
public final class SalvageImport {

    /** The trailer naming the box's {@code HEAD} a salvage commit was merged from. */
    static final String TRAILER = "Gnomish-Salvaged-From";

    private static final Logger log = LoggerFactory.getLogger(SalvageImport.class);

    // The field separator of the trailer read, and its spelling in a git format string.
    private static final String FIELD = "\u001f";
    private static final String FIELD_ESCAPE = "%x1f";

    // A lost compare-and-swap means another importer landed, so the next pass owes nothing.
    private static final int PASSES = 3;

    private final GitRunner runner;
    private final Path cloneDir;
    private final GnomeRangeInspection inspection;
    private final SalvageMerge merge;
    private final RegisteredCommitWrite write;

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
        this.write = new RegisteredCommitWrite(gitObjects, epochs, clock);
    }

    /**
     * Imports the box {@code HEAD} the last harvest of {@code taskId} put in its quarantine.
     *
     * @param taskId the task whose branch and register may move
     * @return landed, owed nothing, or superseded
     * @throws RoundBoundaryViolationException if the box's range changed a factory-owned path, or the
     *     merge would change one
     * @throws GitSalvageFailedException if git could not answer, or the branch kept moving
     */
    SalvageOutcome importHarvested(String taskId) {
        String quarantine = FactoryRegisterRefs.quarantine(taskId).name();
        String head = VerifiedTip.required(
                quarantine, "rev-parse", runner.run(cloneDir, "rev-parse", "--verify", "--quiet", quarantine));
        for (int pass = 1; pass <= PASSES; pass++) {
            String branch = TaskBranchRefs.head(taskId);
            String tip = objectId(taskId, branch, runner.run(cloneDir, "rev-parse", "--verify", "--quiet", branch));
            if (runner.run(cloneDir, "merge-base", "--is-ancestor", head, tip).succeeded()) {
                return SalvageOutcome.OWED_NOTHING;
            }
            String base = objectId(taskId, "merge base", runner.run(cloneDir, "merge-base", head, tip));
            if (named(taskId, head, base, tip)) {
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
                    if (landed(taskId, head, tip, merged.tree())) {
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
     * Lands the salvage commit on {@code tip}: {@code false} when another writer moved the branch
     * first, so the caller reads again.
     */
    private boolean landed(String taskId, String head, String tip, String tree) {
        requireOwnedPathsOf(taskId, tip, tree);
        try {
            write.landTree(taskId, ServiceCommitMessages.salvage(), TRAILER + ": " + head, tip, tree);
            return true;
        } catch (StaleTipException lost) {
            return false;
        } catch (GitObjectsException broken) {
            throw failed(taskId, "salvage landing", UntrustedText.subprocess(String.valueOf(broken.getMessage())));
        }
    }

    /**
     * A salvage commit above the box's base names its {@code HEAD} by the trailer — the only place
     * one can be, since its parent descends from that base.
     */
    private boolean named(String taskId, String head, String base, String tip) {
        GitCommandResult salvages = runner.run(
                cloneDir,
                "log",
                "--no-color",
                "--format=%s" + FIELD_ESCAPE + "%(trailers:key=" + TRAILER + ",valueonly,separator=" + FIELD_ESCAPE
                        + ")",
                base + ".." + tip);
        if (!salvages.succeeded()) {
            throw failed(taskId, "salvage trailer read", salvages.cannotVerifyDetail());
        }
        // @UntrustedParser warrant (design D11): each line becomes whether it is the factory's salvage
        //     subject naming this HEAD (a boolean), compared whole; a gnome commit cannot carry the
        //     salvage subject onto the branch (GnomeRangeInspection).
        return salvages.stdout()
                .forParsing()
                .lines()
                .map(line -> List.of(line.split(FIELD, -1)))
                .anyMatch(fields -> fields.getFirst().equals(ServiceCommitMessages.salvage())
                        && fields.subList(1, fields.size()).contains(head));
    }

    /** The merge changed no factory-owned path: they stay as the tip has them. */
    private void requireOwnedPathsOf(String taskId, String tip, String tree) {
        List<String> diff = new ArrayList<>(List.of("diff-tree", "--quiet", "-r", tip, tree, "--"));
        diff.addAll(FactoryOwnedPaths.pathspec());
        GitCommandResult differs = runner.run(cloneDir, diff.toArray(String[]::new));
        if (differs.succeeded()) {
            return;
        }
        if (differs.exitCode() == 1) {
            throw new RoundBoundaryViolationException(
                    taskId,
                    UntrustedText.factory("the salvage merge of task " + taskId
                            + " would change a factory-owned path; nothing is admitted"));
        }
        throw failed(taskId, "salvage owned-path check", differs.cannotVerifyDetail());
    }

    private String objectId(String taskId, String what, GitCommandResult result) {
        if (!result.succeeded()) {
            throw failed(taskId, what, result.cannotVerifyDetail());
        }
        return VerifiedTip.shaped(what, "salvage import", result);
    }

    private static GitSalvageFailedException failed(String taskId, String what, UntrustedText evidence) {
        return new GitSalvageFailedException(taskId, what, evidence);
    }
}
