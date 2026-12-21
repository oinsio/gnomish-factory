package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TrackerWrite

/**
 * The argument test the specs of the terminal boundaries put on {@code apply}: an outcome lands as
 * the {@code End} of the task run (design D17 of model-task-run-aggregate, task 9.5), so an
 * interaction names the kind of the recorded outcome and the tracker write it owes, as it named the
 * outcome kind on {@code recordOutcome} before.
 */
final class EndCommands {

    private EndCommands() {}

    /** Whether {@code command} ends the run with an outcome of {@code kind}, owing {@code trackerWrite}. */
    static boolean ends(Object command, Class<?> kind, TrackerWrite trackerWrite) {
        command instanceof RunCommand.End && kind.isInstance(command.outcome()) && command.trackerWrite() == trackerWrite
    }

    /** Whether {@code command} ends the run with an outcome of {@code kind}, whatever it owes. */
    static boolean ends(Object command, Class<?> kind) {
        command instanceof RunCommand.End && kind.isInstance(command.outcome())
    }
}
