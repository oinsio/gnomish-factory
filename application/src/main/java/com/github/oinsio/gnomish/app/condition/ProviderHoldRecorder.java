package com.github.oinsio.gnomish.app.condition;

import com.github.oinsio.gnomish.app.port.run.ProviderHold;
import com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal;
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity;
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey;
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord;
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef;
import com.github.oinsio.gnomish.app.port.tracker.ConditionTracker;
import com.github.oinsio.gnomish.app.port.tracker.InstanceId;
import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The recorder of a provider hold a claimed run met (design D10 of add-subscription-limit-gate): the
 * first two steps of the sequence whose third, the release of the claim, is the caller's — (1) record
 * the condition, creating it or updating the open one of the hold's own identity, its key and model
 * scope (design D20: one limit, one condition); (2) mark the task as held by it, with the note.
 * Constructive first (NFR-R1, {@code crash-consistency.md} item 5): the release runs
 * after both, and a kill between any two steps leaves the stale claim the reaper returns.
 *
 * <p><b>Reading.</b> One fresh read of {@link ProviderConditions} per hold: the open condition of the
 * identity is the folded one, so a duplicate another instance wrote is updated through the fold, never
 * beside it, and the strike rule judges the time the read saw.
 *
 * <p><b>The record</b> (FR5, FR11) is {@link ConditionRecordRule}'s: with no open condition of the hold's identity, the hold as met,
 * no strike — a condition of the same key with another scope is another limit, and is neither
 * updated nor counted (D20). When the open condition's time had come ({@link
 * ProviderConditionView#isDue}), the new hold replaces it and adds one strike — a strike only when
 * the replaced time has come, so several slots reporting one rejection count once. Before its time,
 * the reset instant is merged by the fold's own rule, which never shortens a hold ({@link
 * ConditionFold#later}), and no strike is added. A record that would equal the open condition is not
 * written again, so recording one hold twice leaves what one recording left.
 *
 * <p><b>Calling a human</b> (FR11): at {@link #CALLS_A_HUMAN} strikes the condition task written is
 * put into the needs-human state. The call precedes the record's write, so a kill between them leaves
 * a called condition — in force until a human closes it — never a third strike no human was told of;
 * a record the tracker wrote into a new condition task (a human closed the listed one, design D16)
 * calls on the new one too. A condition that has already called a human is not called again.
 *
 * <p><b>Texts.</b> The condition task's text, the note and {@code take}'s line are rendered by the
 * {@link ProviderHoldTexts} it holds, the one renderer of the texts a human reads about a hold.
 *
 * <p><b>Failures</b> are this layer's to report, one coded ERROR per step: a step that fails stops
 * the sequence before the next constructive step, and the caller still releases the claim. Nothing
 * here holds a lock. Immutable after construction.
 *
 * <p>Implements FR5, FR11, FR14, NFR-R1, NFR-O2, UX4 of add-subscription-limit-gate.
 */
public final class ProviderHoldRecorder {

    /** The strike count at which a condition calls a human (FR11). */
    public static final int CALLS_A_HUMAN = 3;

    private static final Logger log = LoggerFactory.getLogger(ProviderHoldRecorder.class);

    private final ProviderConditions conditions;
    private final ConditionRecordRule rule;
    private final ProviderHoldTexts texts;

    /**
     * @param conditions the owner of the folded view, whose tracker is written; never null
     * @param instance this factory instance, named as the record's writer; never null
     * @param texts the renderer of the condition task's text and the task's note; never null
     */
    public ProviderHoldRecorder(ProviderConditions conditions, InstanceId instance, ProviderHoldTexts texts) {
        this.conditions = conditions;
        this.rule = new ConditionRecordRule(instance.value());
        this.texts = texts;
    }

    /**
     * Records {@code hold} as a condition and marks {@code ref} as held by it (steps 1 and 2 of
     * design D10). Never throws for a tracker failure: each failed step is logged and ends the
     * sequence, and the caller releases the claim either way.
     *
     * @param ref the claimed task the hold stopped; never null
     * @param hold the hold its run met; never null
     */
    public void record(TaskRef ref, ProviderHold hold) {
        ConditionKey key = conditions.keyOf(hold.executor());
        ProviderHold recorded;
        try {
            recorded = recordCondition(key, hold);
        } catch (RuntimeException unrecorded) {
            log.error(
                    OperatorEvent.PROVIDER_CONDITION_NOT_RECORDED.head()
                            + "task {}: the provider condition of executor '{}', account '{}' could not be recorded;"
                            + " the task is not marked, and its next round meets the hold again",
                    ref.id(),
                    key.executor(),
                    key.account(),
                    unrecorded);
            return;
        }
        mark(ref, new ConditionIdentity(key, recorded.scope()), recorded);
    }

    /**
     * Marks {@code ref} as held by the condition that refused its round before it started (step 2 of
     * design D10 alone; design D7, D18): that condition is already recorded and no provider was asked,
     * so no record is written and no strike added (FR11). Never throws for a tracker failure: it is
     * logged, and the caller releases the claim either way.
     *
     * @param ref the claimed task whose round the condition refused; never null
     * @param hold the condition's facts, as the refusal carries them; never null
     */
    public void markHeld(TaskRef ref, ProviderHold hold) {
        mark(ref, new ConditionIdentity(conditions.keyOf(hold.executor()), hold.scope()), hold);
    }

    /** The hold's part of {@code take}'s line, under the account it is recorded under (FR14, UX4). */
    public String takeLine(ProviderHoldRefusal held) {
        return texts.takeLine(conditions.keyOf(held.executor()), held);
    }

    /** The renderer this recorder writes with, by which bare {@code take} names a holding condition. */
    public ProviderHoldTexts texts() {
        return texts;
    }

    /**
     * Step 2: the held marker naming the condition's identity (D20), with the note; a failure is
     * logged and ends the sequence.
     */
    private void mark(TaskRef ref, ConditionIdentity held, ProviderHold recorded) {
        ConditionKey key = held.key();
        try {
            conditions.tracker().markHeld(ref, held, texts.note(key, recorded));
        } catch (RuntimeException unmarked) {
            log.error(
                    OperatorEvent.PROVIDER_HOLD_NOT_MARKED.head()
                            + "task {}: the held marker of executor '{}', account '{}' could not be written;"
                            + " the recorded condition holds the task all the same",
                    ref.id(),
                    key.executor(),
                    key.account(),
                    unmarked);
        }
    }

    /**
     * Step 1: reads the open condition of the hold's identity and writes the next record; returns
     * the hold as recorded.
     */
    private ProviderHold recordCondition(ConditionKey key, ProviderHold hold) {
        ProviderConditionView view = conditions.read();
        ProviderCondition open =
                view.open(new ConditionIdentity(key, hold.scope())).orElse(null);
        ConditionRecord record = rule.next(key, hold, open, open != null && view.isDue(open), view.readAt());
        ProviderHold recorded = new ProviderHold(hold.executor(), hold.reason(), record.resetsAt(), record.scope());
        ConditionTracker tracker = conditions.tracker();
        ConditionRef target = open == null ? null : open.refs().getFirst();
        boolean callsHuman = open != null && !open.calledHuman() && record.strikes() >= CALLS_A_HUMAN;
        if (target != null && callsHuman) {
            tracker.callHumanOnCondition(target);
        }
        if (open != null && ConditionRecordRule.unchanged(open, record)) {
            return recorded;
        }
        ConditionRef written =
                tracker.recordCondition(target, record, texts.condition(key, recorded, record.strikes()));
        if (callsHuman && !written.equals(target)) {
            tracker.callHumanOnCondition(written);
        }
        log.info(
                "provider condition of executor '{}', account '{}' recorded as {} ({} strikes)",
                key.executor(),
                key.account(),
                written.id(),
                record.strikes());
        return recorded;
    }
}
