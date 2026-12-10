package com.github.oinsio.gnomish.architecture.seeded;

import com.github.oinsio.gnomish.app.port.tracker.ConditionRef;
import com.github.oinsio.gnomish.app.port.tracker.ConditionTask;
import com.github.oinsio.gnomish.app.port.tracker.Tracker;
import java.util.List;
import java.util.function.Supplier;

/**
 * A class outside the provider-condition owner that reaches the tracker port's condition operations
 * — one by an ordinary call through the whole {@link Tracker}, one by a method reference — the two
 * shapes {@code ProviderConditionOwnerSpec} must see (design D10 of add-subscription-limit-gate, the
 * single-owner row "The folded view of conditions"). Imported alone by the gate's detector feature,
 * never by a production scan.
 */
public final class ConditionOperationSeed {

    private ConditionOperationSeed() {}

    /**
     * Closes a condition task outside the owner.
     *
     * @param tracker the port; never null
     * @param ref the condition task; never null
     */
    public static void close(Tracker tracker, ConditionRef ref) {
        tracker.closeCondition(ref);
    }

    /**
     * Lists the raw condition tasks outside the owner, by a method reference.
     *
     * @param tracker the port; never null
     * @return the listing; never null
     */
    public static Supplier<List<ConditionTask>> listing(Tracker tracker) {
        return tracker::listConditions;
    }
}
