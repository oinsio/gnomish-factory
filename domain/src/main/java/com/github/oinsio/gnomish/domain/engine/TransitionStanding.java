package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * What a task's recorded transition counts and pending signal stand at against a law (design D16,
 * D21 of add-signal-transitions). The counts and the signal are facts of the {@link TaskState}; the
 * limits and the stage an approval leads to are values of the {@link PipelineDefinition} handed in,
 * so one state has a different standing under a newer law.
 *
 * <p>This is the one place a count is joined with its limit for a reader. A report takes the
 * standing and never resolves a limit or chooses a position itself.
 *
 * <p>Implements FR16 of add-signal-transitions.
 *
 * @param rules every rule that took a transition since the last human act, in the order the rules
 *     first fired; copied, unmodifiable, possibly empty
 * @param taskCount the transitions since the last human act, over every rule
 * @param taskLimit the law's task limit
 * @param lifetime the transitions of the task's life, which no human act resets
 * @param gate the pending signal and where its approval leads; empty unless the task waits at a
 *     gate that holds a pending signal
 */
public record TransitionStanding(
        List<RuleCount> rules, int taskCount, int taskLimit, int lifetime, Optional<Gate> gate) {

    public TransitionStanding {
        rules = List.copyOf(rules);
    }

    /**
     * One counted rule against the law.
     *
     * @param rule the rule; never null
     * @param count the transitions it took since the last human act; at least one
     * @param limit its limit under the law, or that the law no longer holds it; never null
     */
    public record RuleCount(RuleRef rule, int count, Limit limit) {}

    /** The limit of a counted rule under the law. */
    public sealed interface Limit {

        /**
         * The law holds the rule.
         *
         * @param value the rule's resolved limit
         */
        record Known(int value) implements Limit {}

        /** The law no longer holds the rule, so its count has no limit. */
        record RuleGone() implements Limit {}
    }

    /**
     * A gate that holds a pending signal.
     *
     * @param signal the pending signal; never null
     * @param approval where an approval leads, as {@link Advancement#afterApproval} answers; never null
     */
    public record Gate(PendingSignal signal, ApprovalTarget approval) {}

    /**
     * The standing of {@code state} against {@code definition}.
     *
     * @param state the task's recorded state; never null
     * @param definition the law to read the limits and the approval's target from; never null
     * @return the standing; never null
     */
    public static TransitionStanding of(TaskState state, PipelineDefinition definition) {
        var counts = state.transitions();
        var rules = new ArrayList<RuleCount>();
        counts.perRule().forEach((rule, count) -> rules.add(new RuleCount(rule, count, limitOf(rule, definition))));
        return new TransitionStanding(
                rules,
                counts.task(),
                definition.transitionLimits().taskLimit(),
                counts.lifetime(),
                gateOf(state, definition));
    }

    private static Limit limitOf(RuleRef ref, PipelineDefinition definition) {
        var rule = Advancement.ruleNamed(definition, ref);
        return rule == null
                ? new Limit.RuleGone()
                : new Limit.Known(definition.transitionLimits().ruleLimitFor(rule));
    }

    private static Optional<Gate> gateOf(TaskState state, PipelineDefinition definition) {
        if (!(state.position() instanceof Position.AwaitingApproval(var stage))) {
            return Optional.empty();
        }
        var pending = state.pendingSignal();
        return pending.map(signal -> new Gate(signal, Advancement.afterApproval(definition, stage, pending)));
    }
}
