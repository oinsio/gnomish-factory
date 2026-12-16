package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.git.UsageHistoryResult
import com.github.oinsio.gnomish.app.port.git.UsageRow
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.Engine
import com.github.oinsio.gnomish.domain.engine.EnginePorts
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.CheckRouting
import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedCheckRounds
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeRetries
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR24 of harden-verification-integrity: the finish and checkpoint reports a take posts list the
 * task's rounds stage by stage, read from the record the real engine left (the rounds it persisted,
 * {@link RecordedHistoryFixtures#recordedBy}) — never from the state the run ends on, which holds
 * none at the pipeline's end and the gate stage's only at a checkpoint — and a history that cannot
 * be read is said in the report, which still posts. The read over a real branch, on both media and
 * across a kill, is {@code TrackerReportRecordIdentitySpec}.
 */
class TakeTrackerReportRoundsSpec extends Specification {

    static final TaskRef REF = new TaskRef('PROJ-2')
    static final InstanceId INSTANCE = new InstanceId('gnomish', 'ab12cd')
    static final TaskContext CONTEXT =
    new TaskContext('PROJ-2', UntrustedText.tracker('Two stages'), UntrustedText.tracker('body'), [])

    Tracker tracker = Mock()
    InMemoryAttemptPersistence persistence = new InMemoryAttemptPersistence()

    def setup() {
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Working(INSTANCE.value()))
    }

    /** {@code implement} then {@code review}, each passing its one {@code files-exist} check in one round. */
    private TaskOutcome run(AdvancementMode review) {
        def stages = [
            stage('implement', AdvancementMode.AUTO),
            stage('review', review)
        ]
        def executor = new ScriptedExecutor()
        stages.each {
            executor.scripted << ExecutionResult.completed(ExecutorUsage.none(),
            new ToolTrace(new AttemptKey('PROJ-2', it.name(), 0), []), [])
        }
        def checks = new ScriptedCheckRounds([
            new Verdict.Pass(null, []),
            new Verdict.Pass(null, [])
        ])
        def ports = new EnginePorts(CheckRouting.of(executor, checks, new ScriptedCheckRounds()),
                new RecordingEventListener(), persistence, VirtualTimeEquipment.on(new VirtualClock()),
                RoundIdentity.inPlace())
        new Engine().run(new PipelineDefinition('1', new AutonomyLimits(5), stages), CONTEXT,
                TaskState.atStageStart('implement'), new FakeWorkspace(), ports)
    }

    private static StageDefinition stage(String name, AdvancementMode advancement) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'm', [:]),
        'instructions.md', [
            VerifyChecks.builtin('files_exist', [files: ['a.txt']])
        ], new AutonomyLimits(1), advancement)
    }

    /** The listing of {@code report}: its lines from the heading to the blank line before the trailer. */
    private static List<String> listing(String report) {
        def lines = report.readLines()
        def from = lines.indexOf('Rounds:')
        lines.subList(from, lines.findIndexOf(from) { it.isEmpty() })
    }

    // Scenario: tracker/tracker-take / The finish report lists every stage's rounds
    def "FR24: the finish report of a run that passed two stages lists both, each with its round and checks"() {
        given:
        def completed = run(AdvancementMode.AUTO) as TaskOutcome.Completed
        String published = null

        when:
        new TakeFinishReport(RecordedHistoryFixtures.recordedBy(persistence)).finish(completed, 'gnomish/PROJ-2',
                TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE), VirtualTimeRetries.terminalWrite())

        then:
        1 * tracker.finish(REF, _ as String) >> { TaskRef ref, String summary ->
            published = summary
        }
        completed.finalState().attempts().isEmpty()
        listing(published)*.replaceAll(/\d+ms\)$/, 'Nms)') == [
            'Rounds:',
            '  Stage implement:',
            '    Round 0: passed (1 checks passed, Nms)',
            '  Stage review:',
            '    Round 0: passed (1 checks passed, Nms)'
        ]

        and: "FR10: the usage block is rendered, the engine's totals being the fold of the recorded rounds"
        published.contains('\nRounds 2, tokens ')
        !published.contains('Usage unavailable')
    }

    // Scenario: tracker/tracker-take / A checkpoint report lists the stages before the gate
    def "FR24: the checkpoint report at a gate lists the stage that advanced before it, and the gate's"() {
        given:
        def paused = run(AdvancementMode.MANUAL) as TaskOutcome.Paused
        String published = null

        when:
        new TakePauseExit(RecordedHistoryFixtures.recordedBy(persistence)).finish(paused, 'gnomish/PROJ-2',
                TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE), VirtualTimeRetries.terminalWrite())

        then:
        1 * tracker.park(REF, ParkReason.CHECKPOINT, _ as String) >> { TaskRef ref, ParkReason reason, String report ->
            published = report
        }
        paused.finalState().attempts()*.stage() == ['review']
        listing(published).findAll {
            it.startsWith('  Stage ')
        } == [
            '  Stage implement:',
            '  Stage review:'
        ]
    }

    // Scenario: tracker/tracker-take / An unreadable round history is said, not hidden
    // Scenario: tracker/tracker-take / An unreadable history is said
    def "FR24, FR10: when the round history cannot be read, the finish report says so, for the rounds and the usage, and the task is finished"() {
        given:
        def completed = run(AdvancementMode.AUTO) as TaskOutcome.Completed
        def read = RecordedHistoryFixtures.answering(new UsageHistoryResult.NotFound())
        String published = null

        when:
        def result = new TakeFinishReport(read).finish(completed, 'gnomish/PROJ-2',
                TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE), VirtualTimeRetries.terminalWrite())

        then:
        1 * tracker.finish(REF, _ as String) >> { TaskRef ref, String summary ->
            published = summary
        }
        result.summary() == published
        published.readLines().contains('Rounds: unavailable — no task branch was found in the clone')
        published.readLines().contains('Usage unavailable — no task branch was found in the clone')
        published.endsWith('\nBranch: gnomish/PROJ-2')
    }

    // Scenario: tracker/tracker-take / A record that disagrees with itself is said
    def "FR10: when the recorded rounds fold to other totals than the run's, the usage is said unavailable and the task is finished"() {
        given: "a record holding the first round only, against the engine's totals of both"
        def completed = run(AdvancementMode.AUTO) as TaskOutcome.Completed
        def first = persistence.entries*.state*.attempts().flatten().first()
        def read = RecordedHistoryFixtures.answering(new UsageHistoryResult.Found([new UsageRow(first)], UsageSnapshot.EMPTY))
        String published = null

        when:
        def result = new TakeFinishReport(read).finish(completed, 'gnomish/PROJ-2',
                TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE), VirtualTimeRetries.terminalWrite())

        then:
        1 * tracker.finish(REF, _ as String) >> { TaskRef ref, String summary ->
            published = summary
        }
        result.summary() == published
        published.readLines().contains('Usage unavailable — the recorded rounds fold to other totals than the task '
                + 'records; `gnomish usage` names both')
        !published.contains('\nRounds 2, tokens ') && !published.contains('\nRounds 1, tokens ')
        published.endsWith('\nBranch: gnomish/PROJ-2')
    }
}
