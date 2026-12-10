package com.github.oinsio.gnomish.app.condition;

import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity;
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey;
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef;
import com.github.oinsio.gnomish.domain.engine.ModelScope;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * The folded view of one listing of the open conditions, judged at the moment it was read (design
 * D6, D10, D11 of add-subscription-limit-gate): what {@link ProviderConditions#read} returns, and what
 * a feed cycle keeps for that cycle and a claimed run takes before a round. Every consumer — the
 * feed's selection, the round gate, the recorder, the closer — asks this view and never the port, so
 * no consumer folds or judges a condition task of its own.
 *
 * <ul>
 *   <li>{@link #inForce()} — the conditions that hold this factory (FR6): open, of an executor its
 *       pipeline declares and of its account for that executor, and either not {@linkplain #due due}
 *       or having called a human;
 *   <li>{@link #open(ConditionIdentity)} — the open condition of one identity, in force or not: the
 *       one the recorder updates; {@link #open(ConditionKey)} — the open conditions of one key, one
 *       per limit, which the gate hands the closer;
 *   <li>{@link #unreadable()} — the condition tasks whose record could not be read, which hold
 *       nothing and are reported (NFR-S1).
 * </ul>
 *
 * <p>Every question is answered per condition (design D20): one key may have several conditions, one
 * per model scope, and none stands for another.
 *
 * <p>Built by {@link ProviderConditions} only; immutable.
 *
 * <p>Implements FR6, FR11, NFR-R2, NFR-R4, NFR-S1 of add-subscription-limit-gate.
 */
public final class ProviderConditionView {

    private final List<ProviderCondition> open;
    private final List<ProviderCondition> inForce;
    private final List<ConditionRef> unreadable;
    private final Instant readAt;

    ProviderConditionView(
            List<ProviderCondition> open,
            List<ProviderCondition> inForce,
            List<ConditionRef> unreadable,
            Instant readAt) {
        this.open = List.copyOf(open);
        this.inForce = List.copyOf(inForce);
        this.unreadable = List.copyOf(unreadable);
        this.readAt = readAt;
    }

    /**
     * Whether {@code condition}'s time has come at {@code now}: it names a reset instant, and that
     * instant plus {@link ProviderConditions#MARGIN} is not later than {@code now} (NFR-R4: a clock
     * that runs behind does not resume early). A condition with no reset instant never comes due.
     */
    static boolean due(ProviderCondition condition, Instant now) {
        Instant resetsAt = condition.resetsAt();
        return resetsAt != null && !resetsAt.plus(ProviderConditions.MARGIN).isAfter(now);
    }

    /** The conditions in force for this factory at {@link #readAt()}, in listing order; never null. */
    public List<ProviderCondition> inForce() {
        return inForce;
    }

    /**
     * Whether a condition in force for this factory covers every model (FR7, D7): the claim hold of
     * the feed. A condition covering some families only holds no claim; the round gate refuses the
     * rounds it covers.
     *
     * @return true when one condition in force has the all-model scope
     */
    public boolean holdsEveryModel() {
        return inForce.stream()
                .anyMatch(
                        condition -> ModelScope.ALL.equals(condition.identity().scope()));
    }

    /**
     * The conditions in force for this factory that name {@code executor}: all of one key, since the
     * factory runs each executor under one account, and one per limit — an all-model condition and a
     * family's are two (design D20).
     *
     * @param executor an executor name; never null
     * @return the conditions, in listing order; empty when none of that executor holds this factory
     */
    public List<ProviderCondition> inForce(String executor) {
        return inForce.stream()
                .filter(condition -> condition.identity().key().executor().equals(executor))
                .toList();
    }

    /**
     * The condition of {@code identity} when it is in force for this factory: the question of the
     * held-task skip (design D7, D20) — a task held by a condition is skipped while <em>that</em>
     * condition holds this factory, never while another of its key does.
     *
     * @param identity an executor, account and model scope; never null
     * @return the folded condition, or empty when no condition of the identity is open and in force here
     */
    public Optional<ProviderCondition> inForce(ConditionIdentity identity) {
        return inForce.stream()
                .filter(condition -> condition.identity().equals(identity))
                .findFirst();
    }

    /**
     * The open conditions of {@code key}, whether or not they are in force here: one per limit.
     *
     * @param key an executor and account; never null
     * @return the folded conditions, in listing order; empty when no condition task of the key is open
     */
    public List<ProviderCondition> open(ConditionKey key) {
        return open.stream()
                .filter(condition -> condition.identity().key().equals(key))
                .toList();
    }

    /**
     * The open condition of {@code identity}, whether or not it is in force here: the one a hold of
     * that key and scope updates (design D20).
     *
     * @param identity an executor, account and model scope; never null
     * @return the folded condition, or empty when no condition task of the identity is open
     */
    public Optional<ProviderCondition> open(ConditionIdentity identity) {
        return open.stream()
                .filter(condition -> condition.identity().equals(identity))
                .findFirst();
    }

    /**
     * Whether {@code condition}'s time had come when this view was read: the question of the strike
     * rule (FR11, a strike only when the replaced time has come).
     *
     * @param condition a condition of this view; never null
     * @return true when it names a reset instant that, with the margin, has passed
     */
    public boolean isDue(ProviderCondition condition) {
        return due(condition, readAt);
    }

    /** The open condition tasks whose record could not be read, in listing order; never null. */
    public List<ConditionRef> unreadable() {
        return unreadable;
    }

    /** The factory's clock when the listing was judged. */
    public Instant readAt() {
        return readAt;
    }
}
