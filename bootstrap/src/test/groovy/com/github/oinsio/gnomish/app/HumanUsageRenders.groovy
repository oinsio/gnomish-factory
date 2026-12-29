package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.LoggingAgentProgressListener
import com.github.oinsio.gnomish.app.port.agent.AgentProgressEvent
import com.github.oinsio.gnomish.app.port.git.RecordedRoundsRead
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.git.UsageHistoryResult
import com.github.oinsio.gnomish.app.port.git.UsageRow
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTask
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.EngineEvent
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.ModelUsage
import com.github.oinsio.gnomish.domain.engine.Participants
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RoundExecutor
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TokenUsage
import com.github.oinsio.gnomish.domain.engine.UsageFold
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeRetries
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.status.AnchorLog
import com.github.oinsio.gnomish.status.LawReadings
import com.github.oinsio.gnomish.status.LoggingEventListener
import com.github.oinsio.gnomish.status.PickupBaseline
import com.github.oinsio.gnomish.status.StatusReport
import com.github.oinsio.gnomish.status.StatusTextRenderer
import com.github.oinsio.gnomish.status.TaskSummary
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Duration
import java.time.Instant

/**
 * The five human renders of a task's usage (design D9 and D11 row 4 of
 * fix-untruthful-operator-reports), each produced by its production class over one task whose two
 * rounds were spent on two models, each with tokens and a cost: the summary line, the status text,
 * the finish report, the agent round's closing line and the execution's closing line. The finish
 * report goes through its real exit ({@link TakeFinishReport}) to a tracker that only records the
 * text; the lines are read off Logback. The checkpoint report renders no usage (FR11), which
 * {@code ParkReportsCarryNoUsageSpec} pins.
 *
 * <p>Test fixture; not production code. Its subject is {@code UsageTextOwnerSpec}.
 */
final class HumanUsageRenders {

    private static final String TASK = 'PROJ-1'
    private static final TaskRef REF = new TaskRef(TASK)
    private static final InstanceId INSTANCE = new InstanceId('gnomish', 'ab12cd')

    /** Two models, each with its tokens and its cost: the usage every render below is given. */
    static final Map<String, ModelUsage> BY_MODEL = [
        'alpha-model': new ModelUsage(new TokenUsage(1, 2, 3, 4), new BigDecimal('0.0123')),
        'zeta-model' : new ModelUsage(new TokenUsage(50, 60, 70, 80), new BigDecimal('1.5')),
    ]

    private HumanUsageRenders() {}

    /** @return each render's name and its text */
    static Map<String, String> all() {
        List<AttemptRecord> rounds = [round(0), round(1)]
        UsageSnapshot totals = rounds.inject(UsageSnapshot.EMPTY) { snapshot, round ->
            UsageFold.fold(snapshot, round)
        }
        def context = new TaskContext(TASK, UntrustedText.tracker('Fix the widget'), UntrustedText.tracker('body'), List.<Decision> of())
        def state = StartStates.inFirstVisit(new Position.PipelineEnd(), 1, rounds, totals, ExecutorVersions.none())
        def recorded = new RecordedRoundsRead([usageHistory: { Path clone, String taskId ->
                new UsageHistoryResult.Found(rounds.collect {
                    new UsageRow(it)
                }, totals)
            }] as TaskStoreGit)
        [
            'summary line' : logged(AnchorLog) {
                AnchorLog.taskSummary(TaskSummary.of(TaskSummary.Outcome.DELIVERED, null, null, state,
                new PickupBaseline(UsageSnapshot.EMPTY), Duration.ofSeconds(4)))
            },
            'status text' : new StatusTextRenderer().renderFull(StatusReport.build(context, state, LawReadings.NOT_READ, null, null, [])),
            'finish report' : published { TakeOrder order ->
                new TakeFinishReport(recorded).finish(new TaskOutcome.Completed(state, context), 'gnomish/' + TASK,
                order, VirtualTimeRetries.terminalWrite())
            },
            'agent round line' : logged(LoggingAgentProgressListener) {
                new LoggingAgentProgressListener().onProgress(new AgentProgressEvent.RoundFinished(
                        BY_MODEL.collectEntries { model, usage ->
                            [(model): usage.tokens()]
                        }, UntrustedText.agent('done')))
            },
            'execution line' : logged(LoggingEventListener) {
                new LoggingEventListener().onEvent(new EngineEvent.ExecutionFinished(new AttemptKey(TASK, 'build', 0),
                Participants.transform('claude', new ExecutorUsage(null, [], BY_MODEL)),
                new RoundExecutor('claude', null), new ExecutionResult.Completed()))
            },
        ]
    }

    private static AttemptRecord round(int index) {
        AttemptRecords.identified(TASK, 'build', RoundToken.of(String.format('%040x', index + 1)), index,
                AttemptRecord.Result.PASSED, Instant.EPOCH, [], new ExecutorUsage(null, [], BY_MODEL), [], Stop.none())
    }

    /** The text the finish exit hands the tracker, through an order whose claim is still ours. */
    private static String published(Closure<?> exit) {
        String text = null
        def task = new TrackerTask(REF, new TaskSnapshot(TASK, UntrustedText.tracker('title'), UntrustedText.tracker('body')),
                new TrackerTaskState.Working(INSTANCE.value()), AbortFacts.none(), false)
        def tracker = [
            fetchTask: { TaskRef ref -> task },
            finish : { TaskRef ref, String summary -> text = summary },
        ] as Tracker
        def stage = new StageDefinition('build', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
        'instructions.md', [], new AutonomyLimits(3), AdvancementMode.MANUAL)
        def run = new RunOrder(Path.of('/nonexistent/gnomish-clone'), null, new PipelineDefinition('1', new AutonomyLimits(3), [stage]), false)
        exit(new TakeOrder(run, task, tracker, INSTANCE))
        assert text != null: 'the exit published nothing'
        text
    }

    /** The lines {@code emitter}'s logger received while {@code emit} ran, one per line. */
    private static String logged(Class<?> emitter, Closure<?> emit) {
        def capture = LogCaptureSupport.attach(emitter)
        try {
            emit()
            capture.list*.formattedMessage.join('\n')
        } finally {
            capture.detach()
        }
    }
}
