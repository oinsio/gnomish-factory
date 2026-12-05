package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.branch.BranchShapeDiagnosis;
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer;
import com.github.oinsio.gnomish.app.port.git.OperatorAdmission;
import com.github.oinsio.gnomish.app.port.git.OperatorAdmission.Delivery;

/**
 * The one line {@code gnomish admit <task>} prints (UX5 of harden-verification-integrity): what
 * landed, or what was refused, why, and the fix — one sentence per {@link OperatorAdmission}
 * variant, so the operator guide can quote each. Captured text leaves its carrier through the log
 * exit before it enters the sentence; the console renders the whole line on its human path.
 *
 * <p>Implements FR22, UX5 of harden-verification-integrity.
 */
final class AdmissionLine {

    private AdmissionLine() {}

    /**
     * The line for {@code admission}.
     *
     * @param taskId the task the command was run for
     * @param admission what the admission found and did
     * @return the line, without its line end
     */
    static String of(String taskId, OperatorAdmission admission) {
        return switch (admission) {
            case OperatorAdmission.Admitted(String register, String tip, String commit, Delivery delivery) ->
                "admitted task " + taskId + ": the range " + register + ".." + tip + " is closed by the factory's"
                        + " commit " + commit + ", which the branch and the register name; "
                        + delivered(taskId, delivery);
            case OperatorAdmission.NothingAbove(var shape, String register, Delivery delivery) ->
                "no admission for task " + taskId + ": it awaits a human (" + shape.label() + ") with nothing above"
                        + " its factory register " + register + "; " + delivered(taskId, delivery);
            case OperatorAdmission.NotAwaiting(var shape) ->
                "no admission for task " + taskId + ": it awaits no human — its branch classifies as "
                        + BranchShapeDiagnosis.phrase(shape) + "; an admission closes only commits pushed onto"
                        + " the branch of a task that awaits a human";
            case OperatorAdmission.RangeRefused(String register, String tip, var violation) ->
                "no admission for task " + taskId + ": " + violation.forLog() + "; nothing moved — remove the"
                        + " range from origin's branch (git push --force-with-lease=" + branch(taskId) + ":" + tip
                        + " origin " + register + ":" + branch(taskId) + ") and push the edits again"
                        + " as ordinary commits";
        };
    }

    /** Whether {@code admission} is a refusal: anything but a landed admission. */
    static boolean refused(OperatorAdmission admission) {
        return !(admission instanceof OperatorAdmission.Admitted);
    }

    /** Whether the pair the command pushed did not reach origin. */
    static boolean undelivered(OperatorAdmission admission) {
        return switch (admission) {
            case OperatorAdmission.Admitted admitted -> admitted.delivery() instanceof Delivery.Undelivered;
            case OperatorAdmission.NothingAbove nothing -> nothing.delivery() instanceof Delivery.Undelivered;
            case OperatorAdmission.NotAwaiting ignored -> false;
            case OperatorAdmission.RangeRefused ignored -> false;
        };
    }

    private static String delivered(String taskId, Delivery delivery) {
        return switch (delivery) {
            case Delivery.Delivered() -> "origin holds the pair";
            case Delivery.NoOrigin() -> "the clone has no origin, so nothing was pushed";
            case Delivery.Undelivered(var reason) ->
                "the push to origin did not land (" + reason.forLog() + ") — nothing was forced; run `gnomish admit "
                        + taskId + "` again to deliver it";
        };
    }

    private static String branch(String taskId) {
        return TaskIdSanitizer.branchName(taskId);
    }
}
