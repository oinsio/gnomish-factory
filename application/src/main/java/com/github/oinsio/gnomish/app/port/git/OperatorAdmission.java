package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.domain.branch.BranchShape;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.Objects;

/**
 * What {@code gnomish admit <task>} found on the branch and did with it (design D27 of
 * harden-verification-integrity): one variant per answer the command prints, so the command's line
 * and its exit code are chosen by an exhaustive switch and no answer is folded into another.
 *
 * <p>Only {@link Admitted} moved anything: the admission commit landed on the tip, the branch and
 * the register in one ref transaction. {@link NothingAbove} and {@link NotAwaiting} found no foreign
 * range — the two answers the operator is told apart — and {@link RangeRefused} found one that
 * fails the gnome range rule; none of the three moved a ref.
 *
 * <p>Implements FR22 of harden-verification-integrity; FR10 of fix-torn-pair-read.
 */
public sealed interface OperatorAdmission {

    /**
     * The foreign range was judged clean and closed by the admission commit.
     *
     * @param register the registered commit the range stood on
     * @param tip the tip the range ended at, the admission commit's only parent
     * @param admission the admission commit the branch and the register now name
     * @param delivery whether origin took the pair
     */
    record Admitted(String register, String tip, String admission, Delivery delivery) implements OperatorAdmission {
        public Admitted {
            Objects.requireNonNull(delivery, "delivery");
        }
    }

    /**
     * The task awaits a human, or its run was aborted, and nothing stands above its register: no
     * admission is owed. A pair
     * an earlier admission landed but never delivered is pushed, so the run that repeats a lost push
     * still delivers it.
     *
     * @param shape the branch's shape, a run {@code Parked}, {@code Aborted} or {@code AwaitingApproval}
     * @param register the registered commit, which is the tip
     * @param delivery whether origin holds the pair
     */
    record NothingAbove(BranchShape shape, String register, Delivery delivery) implements OperatorAdmission {
        public NothingAbove {
            Objects.requireNonNull(shape, "shape");
            Objects.requireNonNull(delivery, "delivery");
        }
    }

    /**
     * The task awaits no human — a round is open, it was delivered, or its branch is quarantined
     * for another reason: an admission is not the way through, and nothing is pushed.
     *
     * @param shape the branch's shape
     */
    record NotAwaiting(BranchShape shape) implements OperatorAdmission {
        public NotAwaiting {
            Objects.requireNonNull(shape, "shape");
        }
    }

    /**
     * The foreign range breaks the gnome range rule — a merge commit, a {@code gnomish: } subject, a
     * factory-owned path outside the decisions subtree — and nothing landed.
     *
     * @param register the registered commit the range stands on, where origin's branch goes back to
     * @param tip the tip the range ends at
     * @param refs the two refs the operator puts back on {@code register}; never null
     * @param violation the violation's own sentence, naming the commit; never null
     */
    record RangeRefused(String register, String tip, PairRefs refs, UntrustedText violation)
            implements OperatorAdmission {
        public RangeRefused {
            Objects.requireNonNull(refs, "refs");
            Objects.requireNonNull(violation, "violation");
        }
    }

    /**
     * The full names of the two refs a task's record moves together, for a command the operator
     * runs by hand (design D9 of fix-torn-pair-read). The git adapter owns both spellings and hands
     * them over here, so this layer spells neither.
     *
     * @param branch the task branch's head, the same name in the clone and at origin
     * @param register the task's factory register, the same name in the clone and at origin
     */
    record PairRefs(String branch, String register) {}

    /** Whether origin took the pair the command pushed. */
    sealed interface Delivery {

        /** Origin holds the branch and the register as the clone does. */
        record Delivered() implements Delivery {}

        /** The clone has no {@code origin}: there is nothing to deliver to. */
        record NoOrigin() implements Delivery {}

        /**
         * The atomic push did not land; nothing was forced, and the next run of the command, or the
         * next touchpoint's reconciliation, delivers it.
         *
         * @param reason git's own words, or the termination; never null
         */
        record Undelivered(UntrustedText reason) implements Delivery {
            public Undelivered {
                Objects.requireNonNull(reason, "reason");
            }
        }
    }
}
