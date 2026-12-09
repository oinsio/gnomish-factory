package com.github.oinsio.gnomish.app.condition;

import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity;
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef;
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A provider condition: one limit of one executor and account, the open condition tasks of one
 * {@link ConditionIdentity} — the key and the model scope — read as one (design D10, D20 of
 * add-subscription-limit-gate). The tracker may hold several condition tasks of one identity — two
 * instances may each record one, since no compare-and-swap decides "the one open condition of a key
 * and scope" — and every reader sees this fold of them instead, built by {@link ConditionFold} alone:
 * the latest reset instant, the highest strike count, a called human when any called one. Tasks of
 * one key with different scopes are different limits, so different conditions, each with its own
 * time and strikes. {@link #refs} names every condition task folded in, so closing this condition
 * closes them all (NFR-R2).
 *
 * <p>Inert value data compared by content; whether it is in force for a factory is the {@link
 * ProviderConditions} owner's question, answered on a {@link ProviderConditionView}.
 *
 * <p>Implements FR5, FR6, FR11, NFR-R2 of add-subscription-limit-gate.
 *
 * @param identity the executor, account and model scope of every folded condition task; never null
 * @param refs every folded condition task, in listing order; never empty
 * @param reason the hold reason of the most recently written record, {@link InfrastructureReason#QUOTA}
 *     or {@link InfrastructureReason#CREDIT}, as {@link ConditionFold} read its token once (a token
 *     this version does not know reads as a quota); never null
 * @param resetsAt the latest reset instant, or {@code null} when any folded record named none: a
 *     record without a time holds until it is closed, and the fold never shortens a hold
 * @param strikes the highest strike count of the folded records
 * @param calledHuman true when any folded condition task has called a human
 */
public record ProviderCondition(
        ConditionIdentity identity,
        List<ConditionRef> refs,
        InfrastructureReason reason,
        @Nullable Instant resetsAt,
        int strikes,
        boolean calledHuman) {

    public ProviderCondition {
        refs = List.copyOf(refs);
    }
}
