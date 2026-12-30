package com.github.oinsio.gnomish.status

import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.PendingSignal
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TransitionCounts
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/** Tasks that took transitions under {@link LawReadings#LAW}, for the specs of the status report. */
final class StatusTransitionsFixture {

    static final RuleRef REVISE = new RuleRef('review', LawReadings.NEEDS_REVISION)

    static final TaskContext CONTEXT = new TaskContext('T-1', UntrustedText.tracker('Fix it'), UntrustedText.tracker('body'), [
        new Decision('patch in place', 'plan', 'alice', null, DecisionScope.TASK)
    ])

    private StatusTransitionsFixture() {}

    /** {@code count} transitions of {@link #REVISE} since the last human act, each opening every second visit. */
    static TransitionCounts revised(int count, int lifetime = count) {
        TransitionCounts.recorded((0..<count).collect {
            signalled(3 + 2 * it)
        }, lifetime)
    }

    static StageVisit signalled(int number) {
        new StageVisit(number, VisitOpening.SIGNALLED, Optional.of(new EntryReason(REVISE, SignalSource.STAGE)))
    }

    /** A task in {@code implement}, in the visit its last transition opened, with no round of it yet. */
    static TaskState revising(TransitionCounts counts) {
        new TaskState(new Position.AtStage('implement'), counts.sinceHumanAct().last(), 0, [], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 0, counts, Optional.empty(), Optional.empty())
    }

    /** A task waiting at the gate of {@code release} with a pending signal. */
    static TaskState gated(TransitionCounts counts = TransitionCounts.none()) {
        new TaskState(new Position.AwaitingApproval('release'), new StageVisit(9, VisitOpening.ADVANCED), 0, [],
        UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0, counts,
        Optional.of(new PendingSignal(LawReadings.CHANGES_NEEDED, SignalSource.STAGE, [])), Optional.empty())
    }

    /**
     * The canonical task of {@link StatusReportReferenceFixture} one visit later, waiting at the gate
     * of {@code release} with a pending signal: the document behind
     * {@code status-report-v1.gate.reference.json}. The canonical document describes a task at a
     * stage, where no signal can be pending, so {@code pendingSignal} is pinned here. It stands in a
     * test tree because {@code PositionConstructionGateSpec} keeps the shared fixtures from
     * constructing a gate.
     */
    static StatusReport referenceGateReport() {
        def canonical = StatusReportReferenceFixture.referenceTaskState()
        def state = new TaskState(new Position.AwaitingApproval('release'), new StageVisit(9, VisitOpening.ADVANCED), 0, [],
        canonical.totals(), ExecutorVersions.none(), [], 0, canonical.transitions(),
        Optional.of(new PendingSignal(LawReadings.CHANGES_NEEDED, SignalSource.STAGE, [])), Optional.empty())
        StatusReport.build(StatusReportReferenceFixture.referenceContext(), state, LawReadings.AT_COMMIT, null, null, [])
    }

    static StatusReport report(TaskState state, StatusLawReading law) {
        StatusReport.build(CONTEXT, state, law, null, null, [])
    }
}
