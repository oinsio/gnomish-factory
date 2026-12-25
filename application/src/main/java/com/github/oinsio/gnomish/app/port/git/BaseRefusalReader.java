package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.untrustedtext.UntrustedText;

/**
 * Whose operator reads the refusal of a base, and so what that operator can do about it. One refresh
 * serves all three, and the advice differs only here (design D11 of fix-torn-pair-read).
 *
 * <p>This is the one owner of that advice, the return of the task included, and the only way to print a
 * {@link BaseRemedy}: a report or a log line has to name its reader.
 *
 * <p>Implements FR12 of fix-torn-pair-read.
 */
public enum BaseRefusalReader {

    /** A task claimed for the first time. Its pin is written with its branch, after the refresh. */
    NEW_TASK("name another base for this task: a branch, a tag or a commit", TaskReturn.AFTER_EITHER_WAY),

    /**
     * A resumed task. Its pin is final, so no other base can be named for it, and a task is never started
     * a second time. A new task gets its own pin when its branch is created.
     */
    PINNED_TASK(
            "close this task and create a new task for the work: the factory does not start a task a second time",
            TaskReturn.AFTER_THE_REPAIR_ONLY),

    /** The startup of an autonomous mode, which reads the branch origin names as its default. */
    STARTUP("make another branch the default branch of origin", TaskReturn.NO_TASK);

    private static final String RETURN_THE_TASK = " Then return the task to work.";

    private final String withoutThisBase;
    private final TaskReturn taskReturn;

    BaseRefusalReader(String withoutThisBase, TaskReturn taskReturn) {
        this.withoutThisBase = withoutThisBase;
        this.taskReturn = taskReturn;
    }

    /**
     * The remedy as this reader's operator can carry it out, the return of the task included where the
     * reader has a task and that way leads back to it.
     *
     * @param remedy the remedy of the refusal; never null
     * @return the instruction, in full sentences; never blank
     */
    public UntrustedText instruction(BaseRemedy remedy) {
        return switch (remedy) {
            case BaseRemedy.RepairThenReturn(UntrustedText action) ->
                UntrustedText.factory(action.forLog() + taskReturn.afterTheOnlyRepair);
            case BaseRemedy.RepairOrReplace(UntrustedText action) ->
                UntrustedText.factory(action.forLog() + taskReturn.beforeTheOtherWay + " If that is not possible, "
                        + withoutThisBase + "." + taskReturn.afterTheOtherWay);
            case BaseRemedy.Replace() ->
                UntrustedText.factory(
                        "Nothing can repair this base, so " + withoutThisBase + "." + taskReturn.afterTheOtherWay);
            case BaseRemedy.ContinueByHand(UntrustedText action) -> action;
        };
    }

    /**
     * The reason followed by the instruction, for a log line or a message that prints one text.
     *
     * @param refusal the refusal; never null
     * @return the one text; never blank
     */
    public UntrustedText reasonAndInstruction(BaseRefusal refusal) {
        return UntrustedText.factory(
                refusal.reason().forLog() + " " + instruction(refusal.remedy()).forLog());
    }

    /**
     * Where the instruction tells the operator to return the task. "The other way" is what the operator
     * does without the refused base.
     */
    private enum TaskReturn {

        /** The task goes on by either way, so one sentence at the end covers both. */
        AFTER_EITHER_WAY(RETURN_THE_TASK, "", RETURN_THE_TASK),

        /** The other way closes the task, so only the repair is followed by a return. */
        AFTER_THE_REPAIR_ONLY(RETURN_THE_TASK, RETURN_THE_TASK, ""),

        /** The reader has no task. */
        NO_TASK("", "", "");

        private final String afterTheOnlyRepair;
        private final String beforeTheOtherWay;
        private final String afterTheOtherWay;

        TaskReturn(String afterTheOnlyRepair, String beforeTheOtherWay, String afterTheOtherWay) {
            this.afterTheOnlyRepair = afterTheOnlyRepair;
            this.beforeTheOtherWay = beforeTheOtherWay;
            this.afterTheOtherWay = afterTheOtherWay;
        }
    }
}
