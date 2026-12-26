package com.github.oinsio.gnomish.domain.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * The transition counts of a task (glossary "Rule limit", "Task limit", "Lifetime count"; design
 * D6, D11, D16 of add-signal-transitions): the signalled transitions taken since the last human act,
 * each as the visit it opened, and the lifetime total, which no act resets. The count of a rule is
 * the number of those transitions that followed it, the task count their number, every transition
 * raising exactly one rule.
 *
 * <p>The transitions are kept, not only counted, because the transition-stopped report lists each
 * with its rule, its source and its visit number (D11), and the state keeps no other record of
 * them: {@link TaskState} holds only its current visit, and the rounds of a closed visit leave the
 * state at {@link TaskState#startOfStage}. A transition is the {@link StageVisit} it opened, {@link
 * VisitOpening#SIGNALLED}, whose {@link EntryReason} names the rule and the source; the visit
 * numbers of a task only rise, so the list is in the order the transitions were taken.
 *
 * <p>{@link TaskState} owns the counts: it raises them in the transition that opens a {@code
 * signalled} visit ({@link #raised}) and resets the working counts in the transitions of a human
 * act ({@link #reset}), both package-private, so no other code moves a count. Outside the engine
 * package a value is had only as {@link #none()}, the counts of a task that took no transition, or
 * as {@link #recorded}, the state mapper's rebuild of what a state file records. There is no public
 * constructor. The readers — {@code Advancement}'s limit check, the state and status mappers and the
 * escalation report — take the queries.
 *
 * <p>A plain final class rather than a record: a record's canonical constructor is as public as the
 * record, which would hand every caller the constructor this type exists to withhold, and PIT cannot
 * redefine a record's bytecode (hcoles/pitest#1285; the precedent is {@link TaskRun}).
 *
 * <p>Implements FR6, FR7, FR8 of add-signal-transitions.
 */
public final class TransitionCounts {

    private static final TransitionCounts NONE = new TransitionCounts(List.of(), 0);

    private final List<StageVisit> sinceHumanAct;
    private final Map<RuleRef, Integer> perRule;
    private final int lifetime;

    private TransitionCounts(List<StageVisit> sinceHumanAct, int lifetime) {
        this.sinceHumanAct = List.copyOf(sinceHumanAct);
        this.perRule = countedPerRule(this.sinceHumanAct);
        this.lifetime = lifetime;
    }

    /**
     * The counts of a task that has taken no signalled transition: every count zero.
     *
     * @return the zero counts; never null
     */
    public static TransitionCounts none() {
        return NONE;
    }

    /**
     * Rebuilds the counts a state file records (design D7; the one reader is the state mapper,
     * {@code StateJsonMapper}). The values are checked as the transitions could have left them: each
     * transition a visit opened {@code signalled}, their visit numbers rising, the lifetime total at
     * least their number.
     *
     * @param sinceHumanAct the visits the transitions since the last human act opened, oldest first;
     *     never null, empty when none was taken
     * @param lifetime the lifetime total, as recorded
     * @return the recorded counts; never null
     * @throws IllegalArgumentException when the values are not counts the transitions could leave
     */
    public static TransitionCounts recorded(List<StageVisit> sinceHumanAct, int lifetime) {
        int previous = 0;
        for (StageVisit opened : sinceHumanAct) {
            requireSignalled(opened);
            if (opened.number() <= previous) {
                throw new IllegalArgumentException("TransitionCounts: the recorded visit " + opened.number()
                        + " does not follow the visit " + previous + " before it");
            }
            previous = opened.number();
        }
        if (lifetime < sinceHumanAct.size()) {
            throw new IllegalArgumentException("TransitionCounts: the lifetime total " + lifetime
                    + " is below the task count " + sinceHumanAct.size());
        }
        return new TransitionCounts(sinceHumanAct, lifetime);
    }

    /**
     * The signalled transitions {@code rule} took since the last human act.
     *
     * @param rule the rule asked about; never null
     * @return the rule's count; zero when it took none
     */
    public int ofRule(RuleRef rule) {
        return perRule.getOrDefault(rule, 0);
    }

    /**
     * The count of every rule that took a transition since the last human act.
     *
     * @return the rule counts, each at least one, in the order the rules first fired; unmodifiable,
     *     empty when none was taken
     */
    public Map<RuleRef, Integer> perRule() {
        return perRule;
    }

    /**
     * The signalled transitions the task took since the last human act, each as the visit it opened
     * — its number, and in its reason the rule and the source — oldest first (design D11).
     *
     * @return the opened visits, each {@link VisitOpening#SIGNALLED}; unmodifiable, empty when none
     *     was taken
     */
    public List<StageVisit> sinceHumanAct() {
        return sinceHumanAct;
    }

    /**
     * The signalled transitions the task took since the last human act, over every rule.
     *
     * @return the task count; never negative
     */
    public int task() {
        return sinceHumanAct.size();
    }

    /**
     * The signalled transitions the task took in its life; no act resets it.
     *
     * @return the lifetime total; at least {@link #task()}
     */
    public int lifetime() {
        return lifetime;
    }

    /**
     * These counts with one more transition, the one that opened {@code opened}: its rule's count,
     * the task count and the lifetime total raised.
     */
    TransitionCounts raised(StageVisit opened) {
        requireSignalled(opened);
        var next = new ArrayList<>(sinceHumanAct);
        next.add(opened);
        return new TransitionCounts(next, lifetime + 1);
    }

    /** These counts after a human act: every rule count and the task count zero, the lifetime total kept (FR8). */
    TransitionCounts reset() {
        return new TransitionCounts(List.of(), lifetime);
    }

    private static void requireSignalled(StageVisit opened) {
        if (opened.opening() != VisitOpening.SIGNALLED) {
            throw new IllegalArgumentException(
                    "TransitionCounts: a transition opens a signalled visit, not one opened " + opened.opening());
        }
    }

    private static Map<RuleRef, Integer> countedPerRule(List<StageVisit> transitions) {
        var counted = new LinkedHashMap<RuleRef, Integer>();
        for (StageVisit opened : transitions) {
            counted.merge(Objects.requireNonNull(opened.reason()).rule(), 1, Integer::sum);
        }
        return Collections.unmodifiableMap(counted);
    }

    @Override
    public boolean equals(@Nullable Object other) {
        return other instanceof TransitionCounts that
                && sinceHumanAct.equals(that.sinceHumanAct)
                && lifetime == that.lifetime;
    }

    @Override
    public int hashCode() {
        return Objects.hash(sinceHumanAct, lifetime);
    }

    @Override
    public String toString() {
        return "TransitionCounts[perRule=" + perRule + ", task=" + task() + ", lifetime=" + lifetime
                + ", sinceHumanAct=" + sinceHumanAct + "]";
    }
}
