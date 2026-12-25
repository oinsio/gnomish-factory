package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException;
import com.github.oinsio.gnomish.subprocess.Termination;

/**
 * What asking the clone for a task's two ids came to: the pair, or the refusal with how the git call
 * ended. {@link FactoryRegisterRead#at} throws the refusal. {@link ClosingPush} answers a failed
 * result instead, and its callers treat an interrupted or timed-out command differently from one
 * that exited, so it needs the ending as a value and not only in the refusal's text.
 *
 * <p>Implements FR2, FR4 of fix-torn-pair-read.
 */
sealed interface PairAnswer {

    /** The two ids were read. */
    record Read(ShownPair pair) implements PairAnswer {}

    /**
     * The two ids could not be read.
     *
     * @param refusal what could not be read, with git's own words
     * @param termination how the git call that did not answer ended
     */
    record Unread(BranchTipUnavailableException refusal, Termination termination) implements PairAnswer {

        /** The refusal of any of the calls a reading makes, with the ending the refusal names. */
        static Unread of(BranchTipUnavailableException refusal) {
            return new Unread(
                    refusal, refusal.cutOff().map(Termination::valueOf).orElse(Termination.EXITED));
        }
    }
}
