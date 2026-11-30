package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.ClosedRound;
import com.github.oinsio.gnomish.domain.engine.AttemptKey;
import com.github.oinsio.gnomish.gitobjects.GitObjects;
import com.github.oinsio.gnomish.gitobjects.ObjectId;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;

/**
 * The judgement of a sandboxed round's snapshot before its state commit is built on it ({@link
 * EnvironmentAttemptPersistence}; FR23 of add-sandbox-core, design D19 of
 * harden-verification-integrity). Two answers, both factory-side:
 *
 * <ul>
 *   <li>the <b>admission</b> ({@link HarvestAdmission}, the one {@link GnomeRangeInspection} of the
 *       range above the register): an admitted snapshot is already on the branch and passes without a
 *       move, while one its admission refused is a boundary violation here — the persist is where the
 *       engine turns a boundary into {@code Aborted};
 *   <li>the <b>identity</b>: the attempt commit carries the subject the snapshot step chose for it.
 *       The admission passes any commit already on the branch without reading its subject, and the
 *       state commit is built on the cell's record with no harvest that could disagree with it, so a
 *       harvest that brought the box's snapshot back stale — an older commit in the quarantine — is
 *       refused here, before anything is written.
 * </ul>
 *
 * <p>Implements FR23 of add-sandbox-core; FR8 of harden-verification-integrity.
 */
final class SnapshotJudgement {

    private final HarvestAdmission admission;
    private final GitObjects gitObjects;

    /**
     * @param runner the git subprocess runner the admission reads the clone through
     * @param cloneDir the factory clone
     * @param gitObjects the bare-object facade over the factory clone, the subject is read through
     */
    SnapshotJudgement(GitRunner runner, Path cloneDir, GitObjects gitObjects) {
        this.admission = new HarvestAdmission(runner, cloneDir);
        this.gitObjects = gitObjects;
    }

    /**
     * Judges {@code round}'s snapshot, whose subject is {@code subject}.
     *
     * @throws RoundBoundaryViolationException if the admission refuses it, or it is not the snapshot
     * @throws GitPersistFailedException if the admission could not judge it
     */
    void judge(String taskId, AttemptKey key, ClosedRound round, String subject) {
        String snapshot = round.attemptCommit();
        switch (admission.admit(taskId, snapshot, AdmissionRule.snapshot(key, round.token(), subject))) {
            case AdmittedRange.Admitted ignored -> {}
            case AdmittedRange.Refused refused -> throw new RoundBoundaryViolationException(taskId, refused.reason());
            case AdmittedRange.Unverified unverified ->
                throw new GitPersistFailedException(
                        taskId, key.stage(), key.attempt(), "harvest admission", unverified.evidence());
        }
        boolean named = gitObjects
                .commitMessage(ObjectId.of(snapshot))
                .map(message -> message.lines().findFirst().orElse(""))
                .filter(subject::equals)
                .isPresent();
        if (!named) {
            throw new RoundBoundaryViolationException(
                    taskId,
                    UntrustedText.factory("the round's attempt commit " + snapshot
                            + " is not its snapshot: it does not carry the subject '" + subject + "'"));
        }
    }
}
