package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.branch.BranchShapeDiagnosis;
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer;
import com.github.oinsio.gnomish.app.port.git.OperatorAdmission;
import com.github.oinsio.gnomish.app.port.git.OperatorAdmission.Delivery;
import com.github.oinsio.gnomish.app.port.git.OperatorAdmission.PairRefs;
import com.github.oinsio.gnomish.domain.branch.BranchShape;
import com.github.oinsio.gnomish.domain.engine.RunState;

/**
 * The one line {@code gnomish admit <task>} prints (UX5 of harden-verification-integrity): what
 * landed, or what was refused, why, and the fix — one sentence per {@link OperatorAdmission}
 * variant, so the operator guide can quote each. Captured text leaves its carrier through the log
 * exit before it enters the sentence; the console renders the whole line on its human path.
 *
 * <p>The command a refused range prints is one atomic push that puts the branch and the register back
 * on the registered commit together (design D9 of fix-torn-pair-read). A push of the branch alone
 * would leave an origin whose register lags with a closing commit its register does not name. The
 * lease is named for the branch only, so git forces no register.
 *
 * <p>The line of a landed admission says what the command wrote, and nothing about where the two refs
 * stand when it is printed: another writer may have moved them since (design D5 of
 * fix-torn-pair-read).
 *
 * <p>Implements FR22, UX5 of harden-verification-integrity; FR16 of model-task-run-aggregate; FR6,
 * FR10, UX1 of fix-torn-pair-read.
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
                        + " commit " + commit + ", written to the branch and the register together; "
                        + delivered(taskId, delivery);
            case OperatorAdmission.NothingAbove(var shape, String register, Delivery delivery) ->
                "no admission for task " + taskId + ": " + standing(shape) + " with nothing above its factory register "
                        + register + "; " + delivered(taskId, delivery);
            case OperatorAdmission.NotAwaiting(var shape) ->
                "no admission for task " + taskId + ": it awaits no human — its branch classifies as "
                        + BranchShapeDiagnosis.phrase(shape) + "; an admission closes only commits pushed onto"
                        + " the branch of a task that awaits a human";
            case OperatorAdmission.RangeRefused(String register, String tip, PairRefs refs, var violation) ->
                "no admission for task " + taskId + ": " + violation.forLog() + "; nothing moved — remove the"
                        + " range from origin's branch (git push --atomic --force-with-lease="
                        + TaskIdSanitizer.branchName(taskId) + ":" + tip
                        + " origin " + register + ":" + refs.branch() + " " + register + ":" + refs.register()
                        + ") and push the edits again as ordinary commits";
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

    /**
     * What a task with nothing above its register stands at: an aborted run awaits no human, so its
     * words say it was aborted (design D19 of model-task-run-aggregate).
     */
    private static String standing(BranchShape shape) {
        return shape instanceof BranchShape.Run(RunState.Aborted())
                ? "its run was aborted (" + shape.label() + ")"
                : "it awaits a human (" + shape.label() + ")";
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
}
