package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.DoNotMutate;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;

/**
 * Why a base was refused, and what repairs it. {@link BaseRefreshOutcome.Refused} and {@link
 * ResumeBaseOutcome.Refused} both carry it, because a resume passes on the refusal of the refresh it
 * delegates to.
 *
 * <p>The refusal does not know who reads it: a new task, a task with a pin and the startup of an
 * autonomous mode get the same one, and only some of them can take another base. So neither part is
 * printed as advice from here. {@link BaseRefusalReader} turns the remedy into the instruction its
 * operator can carry out (design D11 of fix-torn-pair-read).
 *
 * <p>Implements FR12 of fix-torn-pair-read.
 *
 * @param reason names the base and what stood in the way, and gives no instruction. It is carried rather
 *     than rendered where it is composed (design D4 of type-untrusted-text), because git's own words may
 *     be quoted inside it
 * @param remedy what repairs it; every refusal has one
 */
public record BaseRefusal(UntrustedText reason, BaseRemedy remedy) {

    /**
     * A refusal whose obstacle is not the base itself, so another base would meet it too.
     *
     * <p>PIT documented exception ({@code .claude/rules/testing.md}, JVMTI redefinition limit):
     * {@code @DoNotMutate} because the null-return mutant of this method inside a record ends the minion
     * with RUN_ERROR and zero tests run, on every run (hcoles/pitest#1285). {@code BaseRefusalSpec}
     * covers it.
     *
     * @param reason what stood in the way, the factory's own prose; never blank
     * @param action the repair, the factory's own prose; never blank
     * @return the refusal; never null
     */
    @DoNotMutate
    public static BaseRefusal repairable(String reason, String action) {
        return new BaseRefusal(
                UntrustedText.factory(reason), new BaseRemedy.RepairThenReturn(UntrustedText.factory(action)));
    }

    /**
     * A refusal whose obstacle is this very base: the operator repairs it, or does without this base.
     *
     * <p>{@code @DoNotMutate} for the same limit as {@link #repairable}. {@code BaseRefusalSpec} covers it.
     *
     * @param reason what stood in the way, the factory's own prose; never blank
     * @param action the repair, the factory's own prose, true for every reader; never blank
     * @return the refusal; never null
     */
    @DoNotMutate
    public static BaseRefusal replaceable(String reason, String action) {
        return new BaseRefusal(
                UntrustedText.factory(reason), new BaseRemedy.RepairOrReplace(UntrustedText.factory(action)));
    }
}
