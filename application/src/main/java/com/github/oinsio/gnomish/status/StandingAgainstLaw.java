package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.domain.engine.ApprovalTarget;
import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.domain.engine.RuleRef;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.engine.TransitionStanding;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import java.util.ArrayList;

/**
 * Builds the {@link StatusStanding} of a task from its recorded state and a reading of its law
 * (design D21 of add-signal-transitions). The limits and the approval's stage come from {@link
 * TransitionStanding#of} only: nothing here resolves a limit or chooses a position. With no law
 * read, the counts and the pending signal come from the state and the rest is unknown.
 *
 * <p>Kept outside the record, whose methods PIT cannot redefine (hcoles/pitest#1285).
 *
 * <p>Implements FR16, UX4 of add-signal-transitions.
 */
final class StandingAgainstLaw {

    private StandingAgainstLaw() {}

    /**
     * The standing of {@code state} as {@code law} lets it be read. Pure: it reads nothing.
     *
     * @param state the task's recorded state; never null
     * @param law the reading of the task's law; never null
     * @return the standing; never null
     */
    static StatusStanding of(TaskState state, StatusLawReading law) {
        return switch (law) {
            case StatusLawReading.OfRun(var definition) -> against(state, definition, law);
            case StatusLawReading.AtCommit(var definition, var commit) -> against(state, definition, law);
            case StatusLawReading.NotRead(var reason) -> recordedOnly(state, law);
        };
    }

    private static StatusStanding against(TaskState state, PipelineDefinition definition, StatusLawReading law) {
        var standing = TransitionStanding.of(state, definition);
        return new StatusStanding(
                law,
                standing.rules().stream()
                        .map(counted ->
                                new StatusStanding.RuleCount(counted.rule(), counted.count(), limitOf(counted.limit())))
                        .toList(),
                standing.taskCount(),
                new StatusStanding.Limit.Known(standing.taskLimit()),
                standing.lifetime(),
                standing.gate().map(gate -> new StatusStanding.Gate(gate.signal(), approvalOf(gate.approval()))));
    }

    private static StatusStanding recordedOnly(TaskState state, StatusLawReading law) {
        var counts = state.transitions();
        var unknown = new StatusStanding.Limit.Unknown();
        var rules = new ArrayList<StatusStanding.RuleCount>();
        counts.perRule().forEach((rule, count) -> rules.add(new StatusStanding.RuleCount(rule, count, unknown)));
        return new StatusStanding(
                law,
                rules,
                counts.task(),
                unknown,
                counts.lifetime(),
                state.pendingSignal()
                        .map(signal -> new StatusStanding.Gate(signal, new StatusStanding.Approval.Unknown())));
    }

    private static StatusStanding.Limit limitOf(TransitionStanding.Limit limit) {
        return switch (limit) {
            case TransitionStanding.Limit.Known(int value) -> new StatusStanding.Limit.Known(value);
            case TransitionStanding.Limit.RuleGone() -> new StatusStanding.Limit.RuleGone();
        };
    }

    private static StatusStanding.Approval approvalOf(ApprovalTarget target) {
        return switch (target) {
            case ApprovalTarget.Leads(Position position) -> new StatusStanding.Approval.Leads(position);
            case ApprovalTarget.RuleGone(RuleRef rule) -> new StatusStanding.Approval.RuleGone();
        };
    }
}
