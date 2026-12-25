package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.domain.engine.Denial;
import java.util.List;

/**
 * The denials commit (design D16 of fix-egress-denial-channel): the one write that records, in a
 * task's {@code task.json}, the denials a kept guard held that no record at the task's registered
 * commit reports — its interrupted-round denials.
 *
 * <p>A role of one operation, implemented by the container's bare-object writer only: a host round
 * has no guard, so the host writer has none (NG7). Its one consumer is the settlement of a kept box,
 * which writes it before the box goes, and only on a registered commit that is no interrupted
 * verification (the step's choice of carrier; a commit on a snapshot would erase the verification).
 *
 * <p>The commit rewrites {@code task.json} and no other path, stands on the branch tip and lands with
 * its register in one ref transaction, the register moving over the range above it only when that
 * range passed its judgement. It records no outcome and moves no position, so a pickup that sees it
 * and nothing after it does what it would do on the commit below ({@code crash-consistency.md}
 * item 12). A second settlement of the same guard adds nothing: the list holds each entry once by its
 * identity, so running it twice equals running it once.
 *
 * <p>Implements FR16, FR17 of fix-egress-denial-channel.
 */
public interface InterruptedRoundDenialsWrite {

    /**
     * Appends {@code denials} to {@code taskId}'s interrupted-round denials in one denials commit.
     *
     * @param taskId the task whose kept guard was read; never blank
     * @param denials what the guard held that no record reports, as the settlement's merge kept them
     * @return {@code true} when the commit landed; {@code false} when nothing was written — the list
     *     is empty, the registered commit holds no envelope, or every entry is already held
     * @throws GitTaskRepositoryException if git refused to read the pair, or the pair could not be
     *     judged, or the commit could not land (a lost compare-and-swap included); nothing moved then
     * @throws BranchTipUnavailableException if the read of the pair was cut off, by a deadline or a
     *     stop; nothing moved then
     * @throws BoundaryViolationException if a commit of the range above the register breaks the gnome
     *     range rule
     */
    boolean append(String taskId, List<Denial> denials);
}
