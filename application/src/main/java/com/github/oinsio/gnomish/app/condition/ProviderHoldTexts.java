package com.github.oinsio.gnomish.app.condition;

import com.github.oinsio.gnomish.app.port.run.ProviderHold;
import com.github.oinsio.gnomish.app.port.run.ProviderHoldLine;
import com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal;
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey;
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef;
import com.github.oinsio.gnomish.app.port.tracker.ConditionText;
import java.time.Instant;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * The one renderer of the texts a human reads about a recorded provider hold (UX1, NFR-O2 of
 * add-subscription-limit-gate): the condition task's title and text, the note on the task the hold
 * stopped, the clause the daemon's and bare {@code take}'s lines name a holding condition by, and the
 * line {@code take} prints when its claimed run ends on a hold. Every fact comes from the typed hold
 * as recorded — the executor, the account, the reason, the reset time and the models — and the reset
 * time and the facts' clause are rendered by {@link ProviderHoldLine}, the one renderer of a hold's facts, so the condition task, the note and
 * the lines of {@code take} and {@code run} say the same thing in the same words. No provider text and
 * nothing derived from a credential reaches any of them (FR12, NFR-S1): the account is the operator's
 * setting, never read from the executor's environment.
 *
 * <p>The texts open with {@link ProviderHoldLine#facts(ProviderHold, String)}, the one wording of a
 * hold under its account; the way a human ends a hold — closing every open condition task of its
 * account and models, duplicates of design D10 included — is spelled once, here. The line {@code run}
 * prints is {@link ProviderHoldLine#runLine}, since {@code run} records no condition.
 *
 * <p>Implements FR5, FR12, FR14, NFR-O1, NFR-O2, NFR-S1, UX1, UX2, UX3, UX4 of
 * add-subscription-limit-gate.
 *
 * @param line the renderer of a hold's facts and reset time; never null
 */
public record ProviderHoldTexts(ProviderHoldLine line) {

    /** Rejects a null renderer. */
    public ProviderHoldTexts {
        Objects.requireNonNull(line, "line");
    }

    /**
     * The condition task's title and text for {@code hold} as recorded under {@code key} (UX1, UX2):
     * the title names the executor, the account, the limit — the reason and the models — and the
     * reset time; the text says when the hold ends by itself, how a human ends it now (closing every
     * open condition task of the same account and models, since two instances may each have recorded
     * one, design D10, D20), and which setting names the account (FR12).
     *
     * @param key the executor and account of the condition; never null
     * @param hold the hold as the record carries it: its reset time and models are the record's;
     *     never null
     * @param strikes the record's strike count
     * @return the finished title and text; never null
     */
    ConditionText condition(ConditionKey key, ProviderHold hold, int strikes) {
        Instant resetsAt = hold.resetsAt();
        String title = "Provider hold: executor '" + key.executor() + "', account '" + key.account() + "', "
                + hold.reason().wire() + " on " + ProviderHoldLine.models(hold.scope()) + ", "
                + (resetsAt == null ? "until a human closes it" : "until " + line.resetTime(resetsAt));
        String text = "The factory recorded a provider hold: " + line.facts(hold, key.account()) + ".\n\n"
                + (resetsAt == null
                        ? "It names no reset time, so it holds until a human closes it."
                        : "Until its time, no factory of this account starts a round it covers; after its"
                                + " time, the first round it covers decides: a completed round closes it, and the"
                                + " same hold met again replaces its time and adds a strike.")
                + "\n\nStrikes: " + strikes + " (holds met again after the reset time, with no success between;"
                + " at " + ProviderHoldRecorder.CALLS_A_HUMAN + " the condition calls a human and holds until it"
                + " is closed).\n\n"
                + "To end the hold now, close " + everyTask(key, hold) + ": two factories may each have recorded"
                + " one, and the hold lasts while any of them is open. Closing them is the whole action: every"
                + " factory of the account resumes on its next read.\n\n"
                + "The account is the operator's setting factory.provider-accounts." + key.executor()
                + " ('default' when unset); a factory on another account is not held. This is a condition task,"
                + " not a task: no factory claims it.";
        return new ConditionText(title, text);
    }

    /**
     * The note on the task {@code hold} stopped (NFR-O2, UX3): what holds it and until when, how the
     * hold ends, and that it needs no decision — a note, not a park.
     *
     * @param key the executor and account of the condition that holds the task; never null
     * @param hold the hold as the record carries it; never null
     * @return the note; never blank
     */
    String note(ConditionKey key, ProviderHold hold) {
        return "Held by a provider condition: " + line.facts(hold, key.account()) + ". The task is back in Ready"
                + " and needs no decision; it is taken again "
                + (hold.resetsAt() == null ? "" : "after the hold's time, or earlier ")
                + "when a human closes " + everyTask(key, hold) + ".";
    }

    /**
     * The hold's part of the line {@code take} prints when its claimed run ends on a hold (FR14, UX4):
     * the facts under the account, the reset time in the operator's zone and in UTC; the condition
     * task that refused the round, when a recorded condition did; what the run left behind; and, for a
     * hold with no time, that it ends when a human closes its condition task. The release around it is
     * the caller's sentence.
     *
     * @param key the executor and account of the hold; never null
     * @param held the refusal the run ended on; never null
     * @return the clause; never blank
     */
    public String takeLine(ConditionKey key, ProviderHoldRefusal held) {
        ProviderHold hold = held.hold();
        String conditionTask = held.conditionTask();
        String facts = line.facts(hold, key.account());
        return (conditionTask == null
                        ? facts + "; the round is not recorded and no stage attempt is burned"
                        : "the provider condition " + conditionTask + " holds the round: " + facts
                                + "; the round is not started")
                + (hold.resetsAt() == null
                        ? "; the hold ends when a human closes its condition task (" + everyTask(key, hold) + ")"
                        : "");
    }

    /**
     * A condition that holds this factory, as the operator line names it (NFR-O1 of
     * add-subscription-limit-gate, requirement "A hold is reported once per instance"): the account,
     * the hold's facts — executor, reason, reset time, models — whether it has called a human, and
     * every condition task folded into it, so a duplicate two instances recorded (design D10) is
     * closed with the rest.
     *
     * @param condition a folded condition in force for this factory; never null
     * @return the clause; never blank
     */
    public String holding(ProviderCondition condition) {
        var identity = condition.identity();
        var hold =
                new ProviderHold(identity.key().executor(), condition.reason(), condition.resetsAt(), identity.scope());
        return line.facts(hold, identity.key().account())
                + (condition.calledHuman()
                        ? ", and has called a human: it holds until its condition tasks are closed"
                        : "")
                + " (condition tasks "
                + condition.refs().stream().map(ConditionRef::id).collect(Collectors.joining(", ")) + ")";
    }

    /** Every open condition task a human closes to end {@code hold}: its key's and its models' (D10, D20). */
    private static String everyTask(ConditionKey key, ProviderHold hold) {
        return "every open condition task of executor '" + key.executor() + "', account '" + key.account() + "' on "
                + ProviderHoldLine.models(hold.scope());
    }
}
