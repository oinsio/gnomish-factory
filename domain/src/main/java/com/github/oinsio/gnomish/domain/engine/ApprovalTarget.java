package com.github.oinsio.gnomish.domain.engine;

/**
 * {@link Advancement#afterApproval}'s answer to where the approval of a gate leads (design D16, D21
 * of add-signal-transitions): a position, or the case that the gate's pending signal has no rule in
 * the law any more.
 *
 * <p>Inert data: only {@link Advancement} chooses, and every consumer switches over the two answers.
 *
 * <p>Implements FR16 of add-signal-transitions.
 */
public sealed interface ApprovalTarget {

    /**
     * The approval moves the task to {@code position}: the target of the pending signal's rule, or
     * the exit of the gate's stage when no signal is pending.
     *
     * @param position the position after the gate; never null and never a gate
     */
    record Leads(Position position) implements ApprovalTarget {}

    /**
     * The law no longer holds the rule the pending signal needs, so the approval has no target.
     *
     * @param rule the missing rule: the gate's stage and the pending signal; never null
     */
    record RuleGone(RuleRef rule) implements ApprovalTarget {}
}
