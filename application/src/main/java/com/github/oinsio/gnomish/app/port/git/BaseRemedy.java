package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.untrustedtext.UntrustedText;

/**
 * What the operator does about one refused base. The place that refuses the base knows what repairs it
 * and whether the obstacle is the base itself, so it says both here as a value, and a report never has to
 * guess them from the refusal's words (design D11 of fix-torn-pair-read).
 *
 * <p>An action names only a repair, which is true for every reader. It never advises another base,
 * because a task with a pin cannot take one, and it says nothing of returning the task. {@link
 * BaseRefusalReader} adds both.
 *
 * <p>Implements FR12 of fix-torn-pair-read.
 */
public sealed interface BaseRemedy {

    /**
     * The obstacle is outside the base, in the clone or in the access to origin, so the repair is the only
     * way on and the task is returned to work after it.
     *
     * @param action the repair, in full sentences; never blank
     */
    record RepairThenReturn(UntrustedText action) implements BaseRemedy {}

    /**
     * The obstacle is this very base, so the operator repairs it or does without this base.
     *
     * @param action the repair, in full sentences; never blank
     */
    record RepairOrReplace(UntrustedText action) implements BaseRemedy {}

    /** Nothing repairs this base, so the operator can only do without it. */
    record Replace() implements BaseRemedy {}

    /**
     * No repair helps a claimed run of this task, so the task is not returned: the action continues it
     * by hand.
     *
     * @param action the instruction, in full sentences; never blank
     */
    record ContinueByHand(UntrustedText action) implements BaseRemedy {}
}
