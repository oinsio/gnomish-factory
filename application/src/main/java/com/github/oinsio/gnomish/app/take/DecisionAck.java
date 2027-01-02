package com.github.oinsio.gnomish.app.take;

import com.github.oinsio.gnomish.DoNotMutate;
import com.github.oinsio.gnomish.app.port.tracker.HumanReply;
import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.app.port.tracker.Tracker;
import com.github.oinsio.gnomish.app.terminal.EffectObservation;
import com.github.oinsio.gnomish.app.terminal.TerminalEffect;
import com.github.oinsio.gnomish.app.terminal.TerminalEffectDrive;
import com.github.oinsio.gnomish.domain.engine.RunChange;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The human decision as one intent→effect→receipt flow (FR10, FR12, design D5 of
 * harden-task-branch-contract): the decision commit on the task branch is the durable intent, the
 * acknowledge marker on the tracker is the effect, and the marker — written find-then-upsert
 * (FR11) — is its own receipt, so no third write exists.
 *
 * <p>The order is the point. Acknowledging first and committing second freezes, on a kill between
 * them, a task whose tracker says "answered" while its branch has no answer on it — the reply is
 * consumed and lost, because the next collection starts after the ack. Committing first freezes the
 * opposite: a decision durable on the branch whose reply is still pending, which the next pickup
 * re-drives into the same upserted marker (FR12).
 *
 * <p>An intent that recorded nothing owes no acknowledge: a reply at a gate the law cannot open stays
 * pending in the tracker, and the next return collects it (design D25 of add-signal-transitions).
 *
 * <p>Implements FR10, FR12 of harden-task-branch-contract; FR12 of add-tracker-port; FR11, FR15 of
 * add-signal-transitions.
 */
public final class DecisionAck implements TerminalEffect {

    private static final Logger log = LoggerFactory.getLogger(DecisionAck.class);

    /** Appends the human's decision to the task branch, in one commit with the attempt reset. */
    @FunctionalInterface
    public interface DecisionIntent {

        /**
         * Commits the decision.
         *
         * @return what the write answered: only {@link RunChange.Applied} put the decision on the
         *     branch; never null
         */
        RunChange append();
    }

    /**
     * The intent of a re-drive: there is none. The decision is already on the branch, and {@link
     * TerminalEffectDrive#redeliver} never calls {@link #recordIntent()} — so a re-drive that
     * somehow reached it would be re-committing an answer it already holds, which this refuses
     * rather than silently duplicating.
     */
    private static final DecisionIntent ALREADY_COMMITTED = () -> {
        throw new IllegalStateException("a re-driven acknowledge never re-commits its decision");
    };

    private final Tracker tracker;
    private final TaskRef ref;
    private final UntrustedText decisionText;
    private final DecisionIntent intent;
    private @Nullable RunChange answer;
    private boolean recorded;

    private DecisionAck(Tracker tracker, TaskRef ref, UntrustedText decisionText, DecisionIntent intent) {
        this.tracker = tracker;
        this.ref = ref;
        this.decisionText = decisionText;
        this.intent = intent;
    }

    /**
     * Commits {@code decisionText} to the branch and acknowledges it on the tracker, in that order,
     * returning the answer of the write. An answer that recorded nothing is acknowledged nowhere.
     *
     * @param tracker the tracker port the acknowledge is posted through; never null
     * @param ref the task's tracker identity; never null
     * @param decisionText the human's reply, as posted; never blank
     * @param intent commits the decision to the branch; never null
     * @return the answer of the write; an {@link RunChange.Applied} one holds the run the resumed run
     *     continues from; never null
     */
    public static RunChange appendThenAcknowledge(
            Tracker tracker, TaskRef ref, String decisionText, DecisionIntent intent) {
        var ack = new DecisionAck(tracker, ref, UntrustedText.tracker(decisionText), intent);
        TerminalEffectDrive.deliverFresh(ack);
        return ack.answerOfTheWrite();
    }

    /**
     * Re-drives the acknowledge for a decision already durable on the branch — the kill window
     * between the commit and the marker (FR12). The tracker is probed first: a reply that is no
     * longer pending means the marker landed and nothing is written.
     *
     * @param tracker the tracker port the acknowledge is posted through; never null
     * @param ref the task's tracker identity; never null
     * @param decisionText the decision the branch records, to acknowledge; never blank
     */
    public static void redriveAcknowledge(Tracker tracker, TaskRef ref, String decisionText) {
        var ack = new DecisionAck(tracker, ref, UntrustedText.tracker(decisionText), ALREADY_COMMITTED);
        ack.recorded = true;
        TerminalEffectDrive.redeliver(ack);
    }

    /**
     * Whether {@code replies} still holds a reply whose text the branch has already recorded as its
     * last decision — the signature of an intent whose acknowledge never landed.
     *
     * @param replies the replies the tracker reports as posted since the last acknowledge
     * @param decided the branch's own context
     * @return the recorded decision awaiting its acknowledge, or {@code null} when there is none
     */
    public static @Nullable String unacknowledged(List<HumanReply> replies, TaskContext decided) {
        if (replies.isEmpty() || decided.decisions().isEmpty()) {
            return null;
        }
        String lastRecorded = decided.decisions().getLast().body();
        return replies.stream().anyMatch(reply -> reply.body().equals(lastRecorded)) ? lastRecorded : null;
    }

    @Override
    public void recordIntent() {
        RunChange change = intent.append();
        answer = change;
        recorded = change instanceof RunChange.Applied;
    }

    /**
     * A tracker reporting no pending reply has already consumed this decision: the acknowledge
     * landed and only its record was lost. An unaskable tracker re-drives, which the upserted
     * marker makes safe (FR11).
     */
    @Override
    public EffectObservation observeAtTarget() {
        try {
            return tracker.collectDecisions(ref).isEmpty() ? EffectObservation.LANDED : EffectObservation.ABSENT;
        } catch (RuntimeException e) {
            log.warn(
                    OperatorEvent.DECISION_ACK_UNVERIFIED.head()
                            + "could not verify whether the decision acknowledge of {} landed",
                    ref.id(),
                    e);
            return EffectObservation.UNDETERMINED;
        }
    }

    /**
     * PIT documented exception (`.claude/rules/testing.md`, "provably equivalent mutant"):
     * {@code return true} carries no observable consequence for this flow. A {@code false} would
     * only make {@link TerminalEffectDrive} skip {@link #recordReceipt()} — a no-op here, since the
     * upserted marker is its own receipt — and the {@code EffectDelivery} both entry points discard.
     * The acknowledge itself is asserted directly by {@code DecisionAckSpec}'s "posts it once" and
     * "posts nothing" scenarios, so the coverage stands; only the unkillable mutation is exempted.
     */
    @DoNotMutate
    @Override
    public boolean deliver() {
        acknowledgeRecorded();
        return true;
    }

    private void acknowledgeRecorded() {
        if (!recorded) {
            return;
        }
        // The reply is the human's own words, read back off the tracker and echoed to it: the
        // write is where the plane is known, so the exit sits here (design D7 of
        // type-untrusted-text) — stripped and mention-escaped, so a reply quoting @team never pings
        // on the way back and an injected instruction reads as data to the next model on the
        // thread. The inline shape, not the fence (design D6, revised 2026-09-19): the fence's
        // label is the sentence "everything between these markers is machine output", and this
        // block is the opposite — a person's own reply, quoted back to the person who wrote it.
        // Labeling it machine output would be the one thing about it that is untrue.
        tracker.acknowledgeDecision(ref, decisionText.forCommentInline());
    }

    @Override
    public void recordReceipt() {
        // The acknowledge marker is its own receipt: it is written find-then-upsert (FR11), so a
        // re-drive updates it in place rather than adding a second one.
    }

    private RunChange answerOfTheWrite() {
        RunChange change = answer;
        if (change == null) {
            throw new IllegalStateException("the decision intent must hand back what its write answered");
        }
        return change;
    }
}
