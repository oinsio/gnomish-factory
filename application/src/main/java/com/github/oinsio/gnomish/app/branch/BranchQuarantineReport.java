package com.github.oinsio.gnomish.app.branch;

import com.github.oinsio.gnomish.app.port.tracker.AbortFacts;
import com.github.oinsio.gnomish.domain.branch.BranchShape;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;

/**
 * The tracker-facing text of a quarantine: what was found on the branch, how much automatic
 * recovery the task has already consumed, and what a human is being asked to do (FR15, NFR-O2,
 * UX2 of harden-task-branch-contract). It is the whole report, readable without factory logs —
 * an operator who only ever sees the tracker thread still learns the shape, the offending file, and
 * that no crash loop is coming, because the park happened on the FIRST classification.
 *
 * <p>The attempts consumed are stated even though this quarantine spends none: they are the
 * difference between "this branch was born unreadable" and "this branch went unreadable after the
 * factory retried it four times", which is the first thing a diagnosis needs.
 *
 * <p>Implements FR15, NFR-O2, UX2 of harden-task-branch-contract; FR10 of
 * fix-terminal-receipt-convergence; FR23 of harden-verification-integrity; NFR-R2, UX2 of
 * model-task-run-aggregate.
 */
public final class BranchQuarantineReport {

    private BranchQuarantineReport() {}

    /**
     * Composes the {@code park(INFRA)} report text for a quarantined branch.
     *
     * @param taskId the quarantined task; never blank
     * @param shape the non-recoverable shape its branch classified to; never null
     * @param facts the unified recovery accounting as it stands, unchanged by this quarantine;
     *     never null
     * @return finished report text; never blank
     */
    public static String of(String taskId, BranchShape shape, AbortFacts facts) {
        return "Branch quarantined: the task branch for "
                + taskId
                + " classifies as "
                + BranchShapeDiagnosis.phrase(shape)
                + ", which no automatic recovery can converge — retrying it would read the same"
                + " branch again, so the factory stops on the first classification instead of"
                + " looping."
                + consumed(facts)
                + nextStep(taskId, shape);
    }

    /**
     * Composes the {@code park(INFRA)} report text for a boundary violation raised outside a round
     * (design D28 rule 4 of harden-verification-integrity): the violation's own sentence is the
     * diagnosis — it names the commit or the path, and whether the range was admitted by this clone.
     *
     * @param taskId the parked task; never blank
     * @param reason the violation's sentence; never null
     * @param facts the unified recovery accounting as it stands, unchanged by this park; never null
     * @return finished report text; never blank
     */
    public static String ofViolation(String taskId, UntrustedText reason, AbortFacts facts) {
        return "Boundary violation: the resume of "
                + taskId
                + " was refused before anything landed — "
                + reason.forCommentInline()
                + ". Neither the task branch nor its factory register moved; retrying would read the same"
                + " commits again, so the factory stops on the first refusal instead of looping."
                + consumed(facts)
                + " Next: remove the commit the refusal names from origin's task branch and return the task to"
                + " the ready state; if it names a kept box's content, resume with `gnomish take "
                + taskId
                + " --discard-work` instead.";
    }

    /**
     * Composes the {@code park(INFRA)} report text for a delivered task whose record behind the tip
     * cannot be read (design D3 as amended 2026-12-20 of model-task-run-aggregate): the task was
     * delivered, only its finish in the tracker is owed, and the diagnosis names the file of the
     * completed commit the finish would be built from.
     *
     * <p>Implements NFR-R2, UX2 of model-task-run-aggregate.
     *
     * @param taskId the delivered task; never blank
     * @param shape the shape of the file that could not be read; never null
     * @param facts the unified recovery accounting as it stands, unchanged by this park; never null
     * @return finished report text; never blank
     */
    public static String ofDelivered(String taskId, BranchShape shape, AbortFacts facts) {
        return "Delivered task not finished: the task branch for "
                + taskId
                + " is delivered, and only its finish in the tracker is owed, but the record of its completed"
                + " commit classifies as "
                + BranchShapeDiagnosis.phrase(shape)
                + ", so the factory cannot post the finish from it. Neither the task branch nor its factory"
                + " register moved; retrying would read the same commit again, so the factory stops on the"
                + " first read instead of looping."
                + consumed(facts)
                + " Next: the work is delivered; close the task in the tracker by hand.";
    }

    private static String consumed(AbortFacts facts) {
        return " Recovery attempts consumed so far: "
                + facts.count()
                + " ("
                + facts.crashCount()
                + " crashed runs, "
                + facts.recoveryCount()
                + " failed branch repairs); this quarantine spent none of them.";
    }

    /**
     * What the operator is asked to do, which is not the same question for every producer of a
     * quarantine (UX2 of fix-claim-epoch-fence). The three envelope diagnoses name a file on the
     * branch, so "inspect and fix it" is actionable. {@link BranchShape.Bare} names no file — it
     * carries no {@code .gnomish-task/} content at all, and it reaches a quarantine only because
     * the factory routed a fresh-claim shape into the resume table. Telling an operator to fix an
     * offending file there sends them looking for something that does not exist. {@link
     * BranchShape.Unregistered} names no file either: its remedy is a read that fetches the
     * register (design D13 of fix-terminal-receipt-convergence). {@link BranchShape.ForeignRange}
     * is the operator's to admit or remove (design D27, D28 of harden-verification-integrity).
     */
    private static String nextStep(String taskId, BranchShape shape) {
        if (shape instanceof BranchShape.Unregistered) {
            return " Next: run `gnomish status " + taskId + "` to fetch the task's factory register from origin"
                    + " beside its branch. A branch still Unregistered after it has no factory register at"
                    + " origin: inspect it before returning the task to the ready state.";
        }
        if (shape instanceof BranchShape.ForeignRange) {
            return " Next: review the commits above the factory register on origin's branch. To keep them,"
                    + " run `gnomish admit " + taskId + "` before returning the task to the ready state; otherwise"
                    + " remove them from origin's branch and return the task.";
        }
        if (shape instanceof BranchShape.Bare) {
            return " Next: this branch carries no .gnomish-task/ files to inspect — nothing is wrong"
                    + " with its content. Return the task to the ready state; if it quarantines"
                    + " again, report the run, because a branch in this state reaching recovery at"
                    + " all is a factory routing defect rather than a branch an operator can repair.";
        }
        return " Next: inspect the task branch's .gnomish-task/ files against the diagnosis above,"
                + " fix or remove the offending file, and return the task to the ready state.";
    }
}
