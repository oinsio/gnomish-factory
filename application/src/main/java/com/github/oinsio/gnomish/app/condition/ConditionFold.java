package com.github.oinsio.gnomish.app.condition;

import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity;
import com.github.oinsio.gnomish.app.port.tracker.ConditionReading;
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord;
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef;
import com.github.oinsio.gnomish.app.port.tracker.ConditionTask;
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The fold of one listing's open condition tasks into {@link ProviderCondition}s, one per {@link
 * ConditionIdentity} — a key and a model scope (design D10, D20 of add-subscription-limit-gate, "Open
 * conditions of one account are read as one"). Tasks of one key with different scopes are different
 * limits and fold apart: no scope absorbs another, so a five-hour hold over every model never
 * stretches over the time of a weekly hold of one family, nor the reverse. Each rule
 * keeps the longer hold, so a duplicate written by a second instance, or an update one instance lost
 * to another's, can only hold as long as the longest record says (NFR-R2, NFR-S1):
 *
 * <ul>
 *   <li>the reset instant is the latest; a record with none absorbs the rest, since it holds until
 *       closed;
 *   <li>the strike count is the highest;
 *   <li>the condition has called a human when any of its tasks has;
 *   <li>the reason is that of the most recently written record (the first listed on a tie), read
 *       into the contract's vocabulary here and nowhere else ({@link #reasonOf}).
 * </ul>
 *
 * <p>A condition task whose record could not be read has no identity to fold under: it holds nothing
 * (NFR-S1) and is reported apart, by its reference ({@link Folded#unreadable}).
 *
 * <p>Implements FR6, FR11, NFR-R2, NFR-S1 of add-subscription-limit-gate.
 */
final class ConditionFold {

    private ConditionFold() {}

    /**
     * The result of one fold.
     *
     * @param conditions one provider condition per identity, in the order each was first listed
     * @param unreadable the condition tasks whose record could not be read, in listing order
     */
    record Folded(List<ProviderCondition> conditions, List<ConditionRef> unreadable) {}

    /**
     * Folds one listing.
     *
     * @param listed the open condition tasks as {@code listConditions} returned them; never null
     * @return the provider conditions and the unreadable condition tasks; never null
     */
    static Folded fold(List<ConditionTask> listed) {
        Map<ConditionIdentity, List<Entry>> byIdentity = new LinkedHashMap<>();
        List<ConditionRef> unreadable = new ArrayList<>();
        for (ConditionTask task : listed) {
            switch (task.reading()) {
                case ConditionReading.Written written ->
                    byIdentity
                            .computeIfAbsent(written.record().identity(), identity -> new ArrayList<>())
                            .add(new Entry(task.ref(), written.record(), task.calledHuman()));
                case ConditionReading.Unreadable ignored -> unreadable.add(task.ref());
            }
        }
        List<ProviderCondition> conditions = new ArrayList<>();
        byIdentity.forEach((identity, tasks) -> conditions.add(one(identity, tasks)));
        return new Folded(List.copyOf(conditions), List.copyOf(unreadable));
    }

    /** One written condition task, as {@link #fold} groups it under its identity. */
    private record Entry(ConditionRef ref, ConditionRecord record, boolean calledHuman) {}

    private static ProviderCondition one(ConditionIdentity identity, List<Entry> entries) {
        List<ConditionRef> refs = new ArrayList<>();
        ConditionRecord latest = entries.getFirst().record();
        Instant resetsAt = latest.resetsAt();
        int strikes = 0;
        boolean calledHuman = false;
        for (Entry entry : entries) {
            ConditionRecord record = entry.record();
            refs.add(entry.ref());
            if (record.recordedAt().isAfter(latest.recordedAt())) {
                latest = record;
            }
            resetsAt = later(resetsAt, record.resetsAt());
            strikes = Math.max(strikes, record.strikes());
            calledHuman |= entry.calledHuman();
        }
        return new ProviderCondition(identity, refs, reasonOf(latest.reason()), resetsAt, strikes, calledHuman);
    }

    /**
     * The one reading of a record's reason token (design D10 of add-subscription-limit-gate): {@code
     * credit} is a credit hold, and every other token — {@code quota}, a reason of the vocabulary that
     * is no hold, or one this version does not know — reads as a quota hold. The record still holds
     * (NFR-S1: a condition only holds), and every reader of the fold names the same reason.
     *
     * @param token the reason token as the record names it; never null
     * @return {@link InfrastructureReason#QUOTA} or {@link InfrastructureReason#CREDIT}; never null
     */
    static InfrastructureReason reasonOf(String token) {
        return InfrastructureReason.fromWire(token)
                .filter(ConditionFold::isHold)
                .orElse(InfrastructureReason.QUOTA);
    }

    private static boolean isHold(InfrastructureReason reason) {
        return switch (reason) {
            case QUOTA, CREDIT -> true;
            case ENVIRONMENT, NO_RESULT, DEADLINE, REFUSED -> false;
        };
    }

    /**
     * The later of two reset instants, where an absent one holds until closed and so is the latest.
     * The one rule of "never shorten a hold": the fold applies it across an identity's records, and {@link
     * ProviderHoldRecorder} applies it when a hold met before the condition's time updates the record.
     */
    static @Nullable Instant later(@Nullable Instant held, @Nullable Instant next) {
        if (held == null || next == null) {
            return null;
        }
        return next.isAfter(held) ? next : held;
    }
}
