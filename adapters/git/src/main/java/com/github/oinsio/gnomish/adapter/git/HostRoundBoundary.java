package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer;
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException;
import com.github.oinsio.gnomish.domain.engine.AttemptKey;
import com.github.oinsio.gnomish.domain.engine.RoundToken;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import java.util.Optional;

/**
 * The one judgement of a host round's boundary (design D12 of add-git-workflow; design D18 of
 * tighten-spec-contract; design D22 of migrate-verify-to-executor-contract), shared by its two
 * callers in the order each runs it: the host snapshot of a completed round ({@link
 * WorktreeSnapshot}) and the round close ({@link GitAttemptPersistence}). The committed half first —
 * {@code HEAD} on the task branch, then the one {@link GnomeRangeInspection} over {@code base..HEAD}
 * — then the working tree's uncommitted half ({@link EnvelopeRestore#uncommittedEdits}), which must be
 * judged before {@link #restore}: the restore overwrites the state directory from the register, so a
 * judgement after it would see a clean tree.
 *
 * <p>Every answer is a verdict, never a throw: a {@code HEAD} that cannot be read, or that names a
 * branch the clone does not hold, is cannot-verify, so each caller decides what a non-clean verdict comes to — the snapshot declines, the persist
 * throws.
 *
 * <p>Implements FR12 of add-git-workflow; FR13 of harden-logging-observability; FR13 of
 * tighten-spec-contract; FR19 of migrate-verify-to-executor-contract; FR12 of fix-torn-pair-read;
 * FR5 of add-signal-transitions.
 */
final class HostRoundBoundary {

    private final Path worktree;
    private final String branch;
    private final HostBranchProbe probe;
    private final GnomeRangeInspection inspection;
    private final EnvelopeRestore envelope;

    /**
     * @param runner the git subprocess runner
     * @param worktree the task worktree; git runs with it as {@code cwd}
     * @param taskId the tracker's original taskId; names the task branch
     */
    HostRoundBoundary(GitRunner runner, Path worktree, String taskId) {
        this.worktree = worktree;
        this.branch = TaskIdSanitizer.branchName(taskId);
        this.probe = new HostBranchProbe(runner, worktree, taskId);
        this.inspection = new GnomeRangeInspection(runner, worktree);
        this.envelope = new EnvelopeRestore(runner, worktree);
    }

    /**
     * The committed half: {@code HEAD} on the task branch, then {@code base..HEAD} under the host
     * round's rule: no history rewrite, no second parent, no service subject, and no change under the
     * state directory but the round's own answer file ({@link AdmissionRule#hostRound}).
     *
     * @param base the commit the round's range starts above
     * @param key the round's key; with {@code token}, names its answer file
     * @param token the round's token
     * @return clean, the first violation, or cannot-verify
     */
    RangeVerdict committed(String base, AttemptKey key, RoundToken token) {
        return switch (probe.headPosition()) {
            case HeadPosition.OnBranch ignored -> range(base, AdmissionRule.hostRound(key, token));
            case HeadPosition.OffBranch ignored ->
                new RangeVerdict.Violated(UntrustedText.factory("HEAD is not on the task branch \"" + branch + "\""));
            case HeadPosition.Unread unread ->
                unverified("could not read HEAD: " + unread.reason().forLog());
        };
    }

    private RangeVerdict range(String base, AdmissionRule rule) {
        String head;
        try {
            head = probe.readHead();
        } catch (BranchTipUnavailableException unread) {
            return unverified(String.valueOf(unread.getMessage()));
        }
        return inspection.inspect(base, head, rule);
    }

    private RangeVerdict unverified(String why) {
        return new RangeVerdict.CannotVerify(
                UntrustedText.factory("the boundary could not be verified in " + worktree + ": " + why));
    }

    /**
     * The uncommitted half: the working tree's edits under the state directory, the round's own answer
     * file permitted by the same rule as in {@link #committed}.
     */
    RangeVerdict uncommitted(AttemptKey key, RoundToken token) {
        return envelope.uncommittedEdits(AdmissionRule.hostRound(key, token).gnome());
    }

    /** Restores the factory-owned paths from the registered commit; see {@link EnvelopeRestore#restore}. */
    Optional<UntrustedText> restore(RegisteredCommit registered, WriteReading.Refusal refusal) {
        return envelope.restore(registered, refusal);
    }

    /** The branch probe the round close's push guard asks too. */
    HostBranchProbe probe() {
        return probe;
    }
}
