package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.console.DialogConsole;
import com.github.oinsio.gnomish.app.port.console.ConsoleIO;
import com.github.oinsio.gnomish.domain.engine.TaskRun;

/**
 * What {@code run --resume} of a pause continues with ({@link CheckpointApproval#continuePause}): the run
 * its engine starts from, and whether the operator's {@code --decision} was left unrecorded. That happens
 * at a gate the law cannot open: the engine then ends the run as a pipeline mismatch, and nothing else
 * in the output would say that the decision is lost (design D25 of add-signal-transitions).
 *
 * <p>Both continuations run their engine through {@link #drive}, {@link
 * GitResumeContinuation#resumePaused} and {@link ContainerResumeOutcomes#resumePaused}, so the sentence
 * and its place after the report are one. A plain final class rather than a record, because PIT cannot
 * redefine a record that holds behaviour (hcoles/pitest#1285).
 *
 * <p>Implements FR11, FR15 of add-signal-transitions.
 */
final class PauseContinuation {

    /** The sentence printed after the report of the mismatch. */
    static final String DECISION_NOT_RECORDED = "The --decision was not recorded, because the pipeline no longer holds"
            + " what the checkpoint rests on. Give it again with the resume that follows the fix.";

    private final TaskRun run;
    private final boolean decisionUnrecorded;

    PauseContinuation(TaskRun run, boolean decisionUnrecorded) {
        this.run = run;
        this.decisionUnrecorded = decisionUnrecorded;
    }

    /** The run the engine starts from; never null. */
    TaskRun run() {
        return run;
    }

    /**
     * Runs {@code engineRun}, which prints its own report and leaves by an exception at every stop, then
     * says on {@code console} that the decision was not recorded, when it was not.
     *
     * @param console the console the report is printed on; never null
     * @param engineRun the continuation from {@link #run}; never null
     */
    void drive(DialogConsole console, Runnable engineRun) {
        try {
            engineRun.run();
        } finally {
            if (decisionUnrecorded) {
                console.print(DECISION_NOT_RECORDED + ConsoleIO.LINE_END);
            }
        }
    }
}
