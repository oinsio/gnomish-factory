package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.domain.engine.PendingSignal;
import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.domain.engine.RuleRef;
import com.github.oinsio.gnomish.domain.engine.TransitionStanding;
import java.util.List;
import java.util.Optional;

/**
 * What a status report shows of a task's transitions: the recorded counts and pending signal,
 * beside the limits and the approval's stage of the law the report was read against (design D21 of
 * add-signal-transitions). It is the domain's {@link TransitionStanding} with one case more, the
 * law that was not read: a limit and an approval's stage are then unknown, while every recorded
 * fact stays.
 *
 * <p>Inert data. {@link StandingAgainstLaw} builds it.
 *
 * <p>Implements FR16, UX4 of add-signal-transitions.
 *
 * @param law the reading the limits were taken from, or why there is none; never null
 * @param rules every rule that took a transition since the last human act, in the order the rules
 *     first fired; copied, unmodifiable, possibly empty
 * @param taskCount the transitions since the last human act, over every rule
 * @param taskLimit the task limit; never null
 * @param lifetime the transitions of the task's life
 * @param gate the pending signal of the task's gate and where its approval leads; empty when the
 *     task holds no pending signal
 */
public record StatusStanding(
        StatusLawReading law,
        List<RuleCount> rules,
        int taskCount,
        Limit taskLimit,
        int lifetime,
        Optional<Gate> gate) {

    public StatusStanding {
        rules = List.copyOf(rules);
    }

    /**
     * One counted rule.
     *
     * @param rule the rule; never null
     * @param count the transitions it took since the last human act; at least one
     * @param limit its limit; never null
     */
    public record RuleCount(RuleRef rule, int count, Limit limit) {}

    /** The limit a count is shown against. */
    public sealed interface Limit {

        /**
         * The law holds the limit.
         *
         * @param value the limit
         */
        record Known(int value) implements Limit {}

        /** The law was not read. */
        record Unknown() implements Limit {}

        /** The law was read and no longer holds the counted rule. */
        record RuleGone() implements Limit {}
    }

    /**
     * A gate that holds a pending signal.
     *
     * @param signal the pending signal; never null
     * @param approval where an approval leads; never null
     */
    public record Gate(PendingSignal signal, Approval approval) {}

    /** Where the approval of a gate leads. */
    public sealed interface Approval {

        /**
         * The approval moves the task to {@code position}.
         *
         * @param position the position after the gate; never null
         */
        record Leads(Position position) implements Approval {}

        /** The law was not read. */
        record Unknown() implements Approval {}

        /** The law was read and no longer holds the rule the pending signal needs. */
        record RuleGone() implements Approval {}
    }

    /**
     * Whether the task took any transition in its life, which decides if a render shows the
     * transitions at all.
     *
     * @return true when the lifetime total is above zero
     */
    public boolean anyTransition() {
        return lifetime > 0;
    }
}
