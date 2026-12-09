package com.github.oinsio.gnomish.app.condition;

import com.github.oinsio.gnomish.app.port.run.ProviderHold;
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey;
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * The rule that decides the record {@link ProviderHoldRecorder} writes for a hold (FR5, FR11, design
 * D6, D20 of add-subscription-limit-gate): with no open condition of the hold's identity, the hold
 * as met with no strike; when the open condition's time had come, the new hold with one more strike;
 * before its time, the later reset instant by the fold's own rule ({@link ConditionFold#later}) and
 * no strike. The scope is the hold's own, which is the open condition's by the identity (D20). A
 * pure decision with no tracker in it, split from the recorder's sequence of tracker writes.
 *
 * <p>Implements FR5, FR11 of add-subscription-limit-gate.
 *
 * @param recordedBy this factory instance, named as the record's writer; never blank
 */
record ConditionRecordRule(String recordedBy) {

    /**
     * The record to write for {@code hold}, given the open condition of its identity and whether its
     * time had come.
     */
    ConditionRecord next(
            ConditionKey key, ProviderHold hold, @Nullable ProviderCondition open, boolean due, Instant at) {
        String reason = hold.reason().wire();
        if (open == null) {
            return new ConditionRecord(key, reason, hold.scope(), hold.resetsAt(), 0, recordedBy, at);
        }
        if (due) {
            return new ConditionRecord(key, reason, hold.scope(), hold.resetsAt(), open.strikes() + 1, recordedBy, at);
        }
        return new ConditionRecord(
                key,
                reason,
                hold.scope(),
                ConditionFold.later(open.resetsAt(), hold.resetsAt()),
                open.strikes(),
                recordedBy,
                at);
    }

    /**
     * Whether {@code record} says what the folded {@code open} condition already says; the two share
     * one identity by construction, so the scope needs no comparison.
     */
    static boolean unchanged(ProviderCondition open, ConditionRecord record) {
        return open.reason().wire().equals(record.reason())
                && Objects.equals(open.resetsAt(), record.resetsAt())
                && open.strikes() == record.strikes();
    }
}
