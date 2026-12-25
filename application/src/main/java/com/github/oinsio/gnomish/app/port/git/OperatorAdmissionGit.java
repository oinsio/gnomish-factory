package com.github.oinsio.gnomish.app.port.git;

import java.nio.file.Path;

/**
 * The write half of {@code gnomish admit <task>} (design D27 of harden-verification-integrity):
 * over a clone the caller has already reconciled with origin, read the task's pair once, classify
 * it, judge the range above the register, land the admission commit and push the pair. The caller
 * owns the reconcile, through the same ports a resume reconciles with, so the command reads what a
 * resume would read.
 *
 * <p>The command holds no claim, like the delivered cleanup: its ref transaction is the first and
 * only lock it shares with a {@code take} of the same task. A transaction that lost the pair's
 * compare-and-swap reads the pair again and acts on what it finds — an admission another writer
 * landed is answered as {@link OperatorAdmission.NothingAbove}, a resumed task as {@link
 * OperatorAdmission.NotAwaiting}.
 *
 * <p>Implements FR22 of harden-verification-integrity.
 */
public interface OperatorAdmissionGit {

    /**
     * Admits the foreign range of {@code taskId}, or says why there is none to admit.
     *
     * @param cloneDir the clone the task branch and its register live in, already reconciled
     * @param taskId the tracker's original taskId
     * @return what was found and done; never null
     * @throws GitTaskRepositoryException if git refused to read the pair, or the pair could not be
     *     judged, or kept moving under every pass
     * @throws BranchTipUnavailableException if a read of the pair was cut off, by a deadline or a stop
     */
    OperatorAdmission admit(Path cloneDir, String taskId);
}
