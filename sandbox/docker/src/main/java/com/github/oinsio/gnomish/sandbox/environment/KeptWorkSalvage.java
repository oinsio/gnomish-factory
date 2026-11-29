package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;

/**
 * What a resume runs in the salvage helper over a kept box's volume (design D20 of
 * harden-verification-integrity): the salvage commit of the interrupted round's leftovers and the
 * harvest of that commit, both owned by the git adapter ({@code EnvironmentSalvage}), which this
 * module cannot name. The helper is handed over for the call and disposed by its owner after it
 * returns or throws, so the salvage holds it for no longer than the call.
 *
 * <p>Implements FR9, NFR-R4 of harden-verification-integrity.
 */
@FunctionalInterface
public interface KeptWorkSalvage {

    /**
     * Commits and harvests the leftovers in {@code helper}'s working copy, the kept box's volume.
     *
     * @param helper the salvage helper: its {@code exec} runs in the helper container and its {@code
     *     harvest} fetches from it; never null
     */
    void salvage(TaskExecutionEnvironment helper);
}
