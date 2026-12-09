package com.github.oinsio.gnomish.app.condition;

import com.github.oinsio.gnomish.app.ProviderAccounts;
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey;
import com.github.oinsio.gnomish.app.port.tracker.ConditionTracker;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;

/**
 * The one owner of the folded view of provider conditions (design D5, D6, D10 of
 * add-subscription-limit-gate; the single-owner row "The folded view of conditions"): it lists the
 * open condition tasks once per {@link #read}, folds those of one executor, account and model scope
 * into one {@link ProviderCondition} (D20: one limit, one condition) ({@link ConditionFold}), and answers which of them are in force for this
 * factory. The port returns raw condition tasks only, and {@code ProviderConditionOwnerSpec} keeps
 * the port's condition operations inside this package, so the feed's selection, the round gate, the
 * recorder and the closer all read the same fold by the same rule.
 *
 * <p><b>The in-force rule</b> ("A condition is in force by its time or by a human", FR6, NFR-R4): a
 * condition is in force for this factory when it is open — every listed one is — and its executor is
 * one this factory's pipeline declares ({@link DeclaredExecutors}), and its account is this factory's
 * account for that executor ({@link ProviderAccounts#keyOf}), and one of: its reset instant plus
 * {@link #MARGIN} is later than this factory's clock; it has no reset instant; it has called a human.
 * A condition whose time has come stays open and holds nothing until a covered round closes it or
 * meets another hold. An unreadable record holds nothing (NFR-S1).
 *
 * <p>Nothing here blocks under a lock or keeps state between reads: a listing that fails propagates
 * the port's exception to the reader, which decides what a cycle or a round does without a view.
 * Immutable after construction ({@code process-invariants.md}).
 *
 * <p>Implements FR6, NFR-R2, NFR-R4 of add-subscription-limit-gate.
 */
public final class ProviderConditions {

    /**
     * The fixed margin past a reset instant during which a condition still holds (NFR-R4): a clock
     * that runs behind the provider's does not resume early.
     */
    public static final Duration MARGIN = Duration.ofSeconds(60);

    private final ConditionTracker tracker;
    private final ProviderAccounts accounts;
    private final DeclaredExecutors executors;
    private final InstantSource clock;

    /**
     * @param tracker the tracker the conditions are listed from; never null
     * @param accounts the factory's accounts, one per executor; never null
     * @param executors the executors the factory's pipeline declares; never null
     * @param clock the factory's clock; never null
     */
    public ProviderConditions(
            ConditionTracker tracker, ProviderAccounts accounts, DeclaredExecutors executors, InstantSource clock) {
        this.tracker = tracker;
        this.accounts = accounts;
        this.executors = executors;
        this.clock = clock;
    }

    /**
     * Lists the open condition tasks once, folds them by identity and judges each against this factory
     * and its clock.
     *
     * @return the view of this read; never null
     */
    public ProviderConditionView read() {
        ConditionFold.Folded folded = ConditionFold.fold(tracker.listConditions());
        Instant now = clock.instant();
        List<ProviderCondition> inForce = folded.conditions().stream()
                .filter(condition -> inForce(condition, now))
                .toList();
        return new ProviderConditionView(folded.conditions(), inForce, folded.unreadable(), now);
    }

    /**
     * The tracker this owner lists from, for {@link ProviderHoldRecorder}, which writes the record
     * and the held marker to the same tracker its view was read from.
     */
    ConditionTracker tracker() {
        return tracker;
    }

    /**
     * The condition key of {@code executor} under this factory's account for it ({@link
     * ProviderAccounts#keyOf}), the key the in-force rule judges by.
     */
    ConditionKey keyOf(String executor) {
        return accounts.keyOf(executor);
    }

    private boolean inForce(ProviderCondition condition, Instant now) {
        ConditionKey key = condition.identity().key();
        return executors.declares(key.executor())
                && keyOf(key.executor()).equals(key)
                && (condition.calledHuman() || !ProviderConditionView.due(condition, now));
    }
}
