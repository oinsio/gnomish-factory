package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.port.tracker.AbortRecord;
import com.github.oinsio.gnomish.app.port.tracker.ClaimFacts;
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult;
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity;
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord;
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef;
import com.github.oinsio.gnomish.app.port.tracker.ConditionTask;
import com.github.oinsio.gnomish.app.port.tracker.ConditionText;
import com.github.oinsio.gnomish.app.port.tracker.HeartbeatResult;
import com.github.oinsio.gnomish.app.port.tracker.HumanReply;
import com.github.oinsio.gnomish.app.port.tracker.OpenTask;
import com.github.oinsio.gnomish.app.port.tracker.ParkReason;
import com.github.oinsio.gnomish.app.port.tracker.ReadyTask;
import com.github.oinsio.gnomish.app.port.tracker.RemoveStaleClaimResult;
import com.github.oinsio.gnomish.app.port.tracker.RepairIndexResult;
import com.github.oinsio.gnomish.app.port.tracker.TaskRef;
import com.github.oinsio.gnomish.app.port.tracker.Tracker;
import com.github.oinsio.gnomish.app.port.tracker.TrackerFacts;
import com.github.oinsio.gnomish.app.port.tracker.TrackerTask;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import com.github.oinsio.gnomish.status.TrackerCommentLimit;
import com.github.oinsio.gnomish.untrustedtext.TextSafety;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The comment budget backstop (NFR-R3, design D16 of add-decision-arbiter): no text the factory
 * hands the tracker port is longer than {@link TrackerCommentLimit#BUDGET_CHARS}. A tracker refuses
 * a comment over its limit on every retry, so an over-long park would give up with its marker set
 * and every recovery would meet the same refusal — a stall no pickup leaves. A text over the budget
 * is passed on with its head and its tail around one line naming how many characters were removed
 * ({@link TextSafety#capHeadTail}), and one WARN names the operation, the task and the lengths —
 * never the text.
 *
 * <p>Every text-carrying operation of the port passes through here: {@code park} (the report),
 * {@code finish} (the summary), {@code declineFinished} (the message), {@code recordAbort} (the
 * cause, which {@code AbortCauseBudget} already fits on its own), {@code acknowledgeDecision} (the
 * decision text), {@code postNote} (the text), {@code heartbeat} (the progress payload written
 * into the claim marker), {@code markHeld} (the note) and {@code recordCondition} (the condition
 * task's text; FR16 of add-subscription-limit-gate). The other operations carry no text the factory
 * composes — an id, a ref, a short title, the facts an adapter renders — and are forwarded as is.
 *
 * <p>Wrapped around the adapter itself, under every other decorator, by the one funnel a claiming
 * command resolves its tracker through ({@link TrackerWiring#resolveTracker}), so every caller,
 * present and future, is covered by wiring rather than by remembering to fit. The fit of a growing
 * publication stays with its composition owner, {@code TrackerCommentFit}: this class is what
 * catches whatever that owner does not reach.
 *
 * <p>Implements NFR-R3, D16 of add-decision-arbiter.
 */
final class CommentBudgetTracker implements Tracker {

    private static final Logger log = LoggerFactory.getLogger(CommentBudgetTracker.class);

    private final Tracker delegate;

    /** @param delegate the adapter every call is forwarded to; never null */
    CommentBudgetTracker(Tracker delegate) {
        this.delegate = delegate;
    }

    @Override
    public void park(TaskRef ref, ParkReason reason, String report) {
        delegate.park(ref, reason, fitted("park", ref.id(), report));
    }

    @Override
    public void finish(TaskRef ref, String summary) {
        delegate.finish(ref, fitted("finish", ref.id(), summary));
    }

    @Override
    public void declineFinished(TaskRef ref, String message) {
        delegate.declineFinished(ref, fitted("declineFinished", ref.id(), message));
    }

    @Override
    public void recordAbort(TaskRef ref, AbortRecord record) {
        int length = record.cause().length();
        if (length <= TrackerCommentLimit.BUDGET_CHARS) {
            delegate.recordAbort(ref, record);
            return;
        }
        var cut = record.cause().cappedTo(TrackerCommentLimit.BUDGET_CHARS);
        warn("recordAbort", ref.id(), length, cut.length());
        delegate.recordAbort(ref, new AbortRecord(cut, record.instance(), record.at(), record.category()));
    }

    @Override
    public void acknowledgeDecision(TaskRef ref, String decisionText) {
        delegate.acknowledgeDecision(ref, fitted("acknowledgeDecision", ref.id(), decisionText));
    }

    @Override
    public void postNote(TaskRef ref, String text) {
        delegate.postNote(ref, fitted("postNote", ref.id(), text));
    }

    @Override
    public HeartbeatResult heartbeat(TaskRef ref, String progressPayload) {
        return delegate.heartbeat(ref, fitted("heartbeat", ref.id(), progressPayload));
    }

    @Override
    public void markHeld(TaskRef ref, ConditionIdentity condition, String note) {
        delegate.markHeld(ref, condition, fitted("markHeld", ref.id(), note));
    }

    @Override
    public ConditionRef recordCondition(@Nullable ConditionRef open, ConditionRecord record, ConditionText text) {
        String subject = open != null ? open.id() : record.key().executor();
        String fit = fitted("recordCondition", subject, text.text());
        return delegate.recordCondition(open, record, new ConditionText(text.title(), fit));
    }

    /** {@code text} itself within the budget, else its head and tail around the removed length's line. */
    private static String fitted(String operation, String subject, String text) {
        String cut = TextSafety.capHeadTail(text, TrackerCommentLimit.BUDGET_CHARS);
        if (cut.length() != text.length()) {
            warn(operation, subject, text.length(), cut.length());
        }
        return cut;
    }

    private static void warn(String operation, String subject, int length, int published) {
        log.warn(
                OperatorEvent.TRACKER_TEXT_CUT_TO_BUDGET.head()
                        + "tracker {} of {} carried {} characters, over the comment budget of {}; published {}"
                        + " — its head and tail around one line naming the removed length",
                operation,
                subject,
                length,
                TrackerCommentLimit.BUDGET_CHARS,
                published);
    }

    @Override
    public List<ReadyTask> listReady(int limit) {
        return delegate.listReady(limit);
    }

    @Override
    public TrackerTask fetchTask(TaskRef ref) {
        return delegate.fetchTask(ref);
    }

    @Override
    public List<HumanReply> collectDecisions(TaskRef ref) {
        return delegate.collectDecisions(ref);
    }

    @Override
    public ClaimResult claim(TaskRef ref, String instanceId) {
        return delegate.claim(ref, instanceId);
    }

    @Override
    public void release(TaskRef ref) {
        delegate.release(ref);
    }

    @Override
    public void recordProgress(TaskRef ref) {
        delegate.recordProgress(ref);
    }

    @Override
    public List<OpenTask> listOpen() {
        return delegate.listOpen();
    }

    @Override
    public RemoveStaleClaimResult removeStaleClaim(TaskRef ref, ClaimFacts observedClaim) {
        return delegate.removeStaleClaim(ref, observedClaim);
    }

    @Override
    public RepairIndexResult repairIndex(TaskRef ref, TrackerFacts observedFacts) {
        return delegate.repairIndex(ref, observedFacts);
    }

    @Override
    public List<ConditionTask> listConditions() {
        return delegate.listConditions();
    }

    @Override
    public void closeCondition(ConditionRef ref) {
        delegate.closeCondition(ref);
    }

    @Override
    public void callHumanOnCondition(ConditionRef ref) {
        delegate.callHumanOnCondition(ref);
    }
}
