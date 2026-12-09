package com.github.oinsio.gnomish.sample;

import com.github.oinsio.gnomish.app.port.tracker.AbortFacts;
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
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot;
import com.github.oinsio.gnomish.app.port.tracker.Tracker;
import com.github.oinsio.gnomish.app.port.tracker.TrackerFacts;
import com.github.oinsio.gnomish.app.port.tracker.TrackerTask;
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState;
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A do-nothing {@link Tracker} implementation. Every member of the port's DTO family is named
 * here on purpose: the point of this class is that all of them are reachable from the single
 * declared {@code gnomish-plugin-api} dependency (UX3).
 */
final class SampleTracker implements Tracker {

    @Override
    public List<ReadyTask> listReady(int limit) {
        return List.of();
    }

    @Override
    public TrackerTask fetchTask(TaskRef ref) {
        return new TrackerTask(
                ref,
                new TaskSnapshot(ref.id(), UntrustedText.tracker("sample"), UntrustedText.tracker("")),
                new TrackerTaskState.Ready(),
                AbortFacts.none(),
                false);
    }

    @Override
    public List<HumanReply> collectDecisions(TaskRef ref) {
        return List.of();
    }

    @Override
    public ClaimResult claim(TaskRef ref, String instanceId) {
        return new ClaimResult.Acquired(new ClaimEpoch(1));
    }

    @Override
    public void release(TaskRef ref) {}

    @Override
    public void park(TaskRef ref, ParkReason reason, String report) {}

    @Override
    public void finish(TaskRef ref, String summary) {}

    @Override
    public void declineFinished(TaskRef ref, String message) {}

    @Override
    public void recordAbort(TaskRef ref, AbortRecord record) {}

    @Override
    public void recordProgress(TaskRef ref) {}

    @Override
    public void acknowledgeDecision(TaskRef ref, String decisionText) {}

    @Override
    public void postNote(TaskRef ref, String text) {}

    @Override
    public List<OpenTask> listOpen() {
        return List.of();
    }

    @Override
    public HeartbeatResult heartbeat(TaskRef ref, String progressPayload) {
        return new HeartbeatResult.ClaimGone();
    }

    @Override
    public RemoveStaleClaimResult removeStaleClaim(TaskRef ref, ClaimFacts observedClaim) {
        return new RemoveStaleClaimResult.Removed();
    }

    @Override
    public RepairIndexResult repairIndex(TaskRef ref, TrackerFacts observedFacts) {
        return new RepairIndexResult.Unchanged(observedFacts);
    }

    @Override
    public List<ConditionTask> listConditions() {
        return List.of();
    }

    @Override
    public ConditionRef recordCondition(@Nullable ConditionRef open, ConditionRecord record, ConditionText text) {
        return open != null ? open : new ConditionRef("sample-condition");
    }

    @Override
    public void closeCondition(ConditionRef ref) {}

    @Override
    public void callHumanOnCondition(ConditionRef ref) {}

    @Override
    public void markHeld(TaskRef ref, ConditionIdentity condition, String note) {}
}
