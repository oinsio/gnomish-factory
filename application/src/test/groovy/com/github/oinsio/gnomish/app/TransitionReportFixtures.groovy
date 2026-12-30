package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.EntryReason
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.PendingSignal
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TransitionCounts
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeRetries
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.TransitionLimits
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * A task whose rounds gave signals, and the two take exits that report it to the tracker, for the
 * specs of FR16 of add-signal-transitions. The law is {@code implement}, {@code review} with a
 * {@code manual} gate whose signal {@code changes-needed} leads to {@code fix-code}, then
 * {@code fix-code} itself. Its rule limit is 5 and its task limit 15.
 *
 * <p>Test fixture, not production code.
 */
final class TransitionReportFixtures {

    static final TaskRef REF = new TaskRef('PROJ-1')
    static final InstanceId INSTANCE = new InstanceId('gnomish', 'ab12cd')
    static final String BRANCH = 'gnomish/PROJ-1'
    static final TaskContext CONTEXT = context([])

    private TransitionReportFixtures() {}

    static TaskContext context(List<Decision> decisions) {
        new TaskContext(REF.id(), UntrustedText.tracker('Fix the widget'), UntrustedText.tracker('body'), decisions)
    }

    static PipelineDefinition law(String gate = 'review', String signal = 'changes-needed', String target = 'fix-code') {
        def rule = new TransitionRule(new Signal(signal), target, [SignalSource.STAGE] as Set, OptionalInt.empty(), Optional.empty())
        new PipelineDefinition('1', new AutonomyLimits(3), [
            stage('implement'),
            stage(gate, AdvancementMode.MANUAL, [rule]),
            stage(target)
        ], null, [], [], [], new TransitionLimits(5, 15))
    }

    private static StageDefinition stage(String name, AdvancementMode mode = AdvancementMode.AUTO, List<TransitionRule> rules = []) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [], new AutonomyLimits(3), mode, false, null, rules, Optional.empty())
    }

    /** {@code count} transitions of {@code gate}'s rule since the last human act, {@code lifetime} over the task's life. */
    static TransitionCounts taken(int count, int lifetime = count, String gate = 'review', String signal = 'changes-needed') {
        def reason = new EntryReason(new RuleRef(gate, new Signal(signal)), SignalSource.STAGE)
        TransitionCounts.recorded((0..<count).collect {
            new StageVisit(3 + 2 * it, VisitOpening.SIGNALLED, Optional.of(reason))
        }, lifetime)
    }

    /** The task at {@code gate}, whose passing round gave {@code signal}. */
    static TaskState gated(TransitionCounts counts, String gate = 'review', String signal = 'changes-needed') {
        new TaskState(new Position.AwaitingApproval(gate), new StageVisit(6, VisitOpening.ADVANCED), 0, [],
        UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0, counts,
        Optional.of(new PendingSignal(new Signal(signal), SignalSource.STAGE, [])), Optional.empty())
    }

    /** The task at the end of the pipeline. */
    static TaskState finished(TransitionCounts counts) {
        new TaskState(new Position.PipelineEnd(), new StageVisit(8, VisitOpening.ADVANCED), 0, [], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 0, counts, Optional.empty(), Optional.empty())
    }

    static TakeOrder order(Tracker tracker, PipelineDefinition law = law()) {
        TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE, law)
    }

    /**
     * A tracker that holds the claim and keeps every published report in {@code published}. A map
     * coercion and not a mock, so a report is captured the same way in every spec.
     */
    static Tracker publishingTo(List<String> published) {
        [
            fetchTask: { TaskRef ref ->
                TrackerTaskFixtures.taskWith(ref, new TrackerTaskState.Working(INSTANCE.value()))
            },
            park: { TaskRef ref, reason, String report ->
                published << report; null
            },
            finish: { TaskRef ref, String summary ->
                published << summary; null
            }
        ] as Tracker
    }

    /** The checkpoint report a fresh gate publishes for {@code state}. */
    static String checkpoint(TaskState state, PipelineDefinition law = law(), TaskContext context = CONTEXT) {
        published { Tracker tracker ->
            new TakePauseExit(RecordedHistoryFixtures.none()).finish(
            new TaskOutcome.Paused(state, context, (state.position() as Position.AwaitingApproval).stage()),
            BRANCH, order(tracker, law), VirtualTimeRetries.terminalWrite())
        }
    }

    /** The finish report a fresh completion publishes for {@code state}. */
    static String finish(TaskState state) {
        published { Tracker tracker ->
            new TakeFinishReport(RecordedHistoryFixtures.none()).finish(
            new TaskOutcome.Completed(state, CONTEXT), BRANCH, order(tracker), VirtualTimeRetries.terminalWrite())
        }
    }

    /** The one report {@code exit} publishes on the tracker it is handed. */
    static String published(Closure<TakeResult> exit) {
        List<String> reports = []
        exit(publishingTo(reports))
        assert reports.size() == 1
        reports.first()
    }
}
