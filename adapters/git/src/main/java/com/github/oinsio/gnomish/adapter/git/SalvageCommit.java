package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.adapter.git.FactoryRegisterRead.RegisterReading;
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource;
import com.github.oinsio.gnomish.gitobjects.CommitMetadata;
import com.github.oinsio.gnomish.gitobjects.GitObjectsException;
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import com.github.oinsio.gnomish.gitobjects.StaleTipException;
import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The salvage commit of a box, written and recognised (design D21 of harden-verification-integrity):
 * the tree the factory merged from the box's content, its factory-owned paths held to the tip's, the
 * tip its only parent, the salvage subject stamped with the claim epoch, and a trailer naming the
 * box's {@code HEAD} — the one mark by which a later pass of {@link SalvageImport} finds that the
 * box owes nothing. It lands through the pair's owner ({@link PairCommitWrite}) with the reading and
 * the judgement of the range above the register the import made (design D22, D26).
 *
 * <p>Implements FR9, FR17, NFR-R6 of harden-verification-integrity.
 */
@UntrustedParser
final class SalvageCommit {

    /** The trailer naming the box's {@code HEAD} a salvage commit was merged from. */
    static final String TRAILER = "Gnomish-Salvaged-From";

    // The field separator of the trailer read, and its spelling in a git format string.
    private static final String FIELD = "\u001f";
    private static final String FIELD_ESCAPE = "%x1f";

    private final GitRunner runner;
    private final Path cloneDir;
    private final PairCommitWrite write;
    private final ClaimEpochSource epochs;
    private final InstantSource clock;

    SalvageCommit(
            GitRunner runner, Path cloneDir, PairCommitWrite write, ClaimEpochSource epochs, InstantSource clock) {
        this.runner = runner;
        this.cloneDir = cloneDir;
        this.write = write;
        this.epochs = epochs;
        this.clock = clock;
    }

    /**
     * Lands the salvage commit on the reading's tip through the pair's owner: {@code false} when
     * another writer moved the branch or the register first, so the caller reads again.
     */
    boolean landed(String taskId, String head, RegisterReading reading, JudgedRange judged, String tree) {
        requireOwnedPathsOf(taskId, reading.tip(), tree);
        String stamped = ClaimEpochTrailer.stamp(
                ServiceCommitMessages.salvage(), epochs.epochFor(taskId).orElse(null));
        String trailer = TRAILER + ": " + head;
        String message = stamped + (stamped.contains("\n\n") ? "\n" : "\n\n") + trailer;
        Instant now = clock.instant();
        var metadata = new CommitMetadata(
                TaskLifecycleCommitWriter.FACTORY_IDENTITY,
                now,
                TaskLifecycleCommitWriter.FACTORY_IDENTITY,
                now,
                message);
        try {
            write.land(
                    taskId,
                    new PairCommitWrite.Draft(List.of(), metadata, Optional.of(ObjectId.of(tree))),
                    reading,
                    judged);
            return true;
        } catch (StaleTipException lost) {
            return false;
        } catch (GitObjectsException broken) {
            throw SalvageImport.failed(
                    taskId, "salvage landing", UntrustedText.subprocess(String.valueOf(broken.getMessage())));
        }
    }

    /**
     * A salvage commit above the box's base names its {@code HEAD} by the trailer — the only place
     * one can be, since its parent descends from that base.
     */
    boolean names(String taskId, String head, String base, String tip) {
        GitCommandResult salvages = runner.run(
                cloneDir,
                "log",
                "--no-color",
                "--format=%s" + FIELD_ESCAPE + "%(trailers:key=" + TRAILER + ",valueonly,separator=" + FIELD_ESCAPE
                        + ")",
                base + ".." + tip);
        if (!salvages.succeeded()) {
            throw SalvageImport.failed(taskId, "salvage trailer read", salvages.cannotVerifyDetail());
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
        throw SalvageImport.failed(taskId, "salvage owned-path check", differs.cannotVerifyDetail());
    }
}
