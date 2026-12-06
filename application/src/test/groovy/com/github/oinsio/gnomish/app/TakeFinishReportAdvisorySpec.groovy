package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.Engine
import com.github.oinsio.gnomish.domain.engine.EnginePorts
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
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
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR6, UX2, FR24 of harden-verification-integrity, end to end over the real engine and the reports a
 * take publishes to the tracker: an advisory {@code shell} check that fails with three findings does
 * not block the stage — no attempt is burned — and its three findings are on the task, each tagged
 * {@code advisory}, distinct from a failure. The reports list the rounds the engine persisted, as the
 * branch records them ({@link RecordedHistoryFixtures#recordedBy}), never the state the run ends on —
 * so a note of a stage the pipeline advanced past still reaches the finish report.
 */
class TakeFinishReportAdvisorySpec extends Specification {

    static final TaskRef REF = new TaskRef('PROJ-7')
    static final InstanceId INSTANCE = new InstanceId('gnomish', 'ab12cd')
    static final TaskContext CONTEXT =
    new TaskContext('PROJ-7', UntrustedText.tracker('Lint it'), UntrustedText.tracker('body'), [])

    Tracker tracker = Mock()
    InMemoryAttemptPersistence persistence = new InMemoryAttemptPersistence()

    static final Verdict LINT_FAIL = new Verdict.Fail([
        new Finding('unused import', 'A.java:1', null),
        new Finding('line too long', 'B.java:7', null),
        new Finding('missing javadoc', 'C.java:3', null),
    ])

    static final List<String> ADVISORY_LINES = [
        'advisory: command:./lint: unused import (A.java:1)',
        'advisory: command:./lint: line too long (B.java:7)',
        'advisory: command:./lint: missing javadoc (C.java:3)',
    ]

    /**
     * A pipeline whose stages each allow one attempt: {@code lint}, checked by one {@code shell} lint
     * check of {@code severity}, then the unchecked {@code later} ones — run by the real engine, every
     * round persisted to {@link #persistence}.
     */
    private TaskOutcome run(Severity severity, Verdict lintVerdict, AdvancementMode advancement = AdvancementMode.AUTO,
            List<String> later = []) {
        def lint = VerifyChecks.command('./lint')
        def check = new VerifyCheck.Executor(lint.token(), lint.executorName(), lint.checkId(), lint.settings(),
                lint.interval(), lint.timeout(), lint.timeoutClass(), lint.pinPaths(), lint.threshold(),
                lint.expected(), severity)
        def stages = [
            stage('lint', [check], advancement)
        ] + later.collect {
            stage(it, [], AdvancementMode.AUTO)
        }
        def executor = new ScriptedExecutor()
        stages.each {
            executor.scripted << ExecutionResult.completed(ExecutorUsage.none(),
            new ToolTrace(new AttemptKey('PROJ-7', it.name(), 0), []), [])
        }
        def ports = new EnginePorts(CheckRouting.of(executor, new ScriptedCheckRounds(),
                new ScriptedCheckRounds([lintVerdict]), new ScriptedCheckRounds()), new RecordingEventListener(),
                persistence, VirtualTimeEquipment.on(new VirtualClock()), RoundIdentity.inPlace())
        new Engine().run(new PipelineDefinition('1', new AutonomyLimits(5), stages), CONTEXT,
                TaskState.atStageStart('lint'), new FakeWorkspace(), ports)
    }

    private static StageDefinition stage(String name, List<VerifyCheck> checks, AdvancementMode advancement) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'm', [:]),
        'instructions.md', checks, new AutonomyLimits(1), advancement)
    }

    private static List<String> advisoryLines(String published) {
        published.readLines()*.trim().findAll { it.startsWith('advisory: ') }
    }

    /** The finish report the fresh exit posts for {@code completed}, its rounds read from the record. */
    private String finishReport(TaskOutcome completed) {
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Working(INSTANCE.value()))
        String published = null
        tracker.finish(REF, _ as String) >> { TaskRef ref, String summary ->
            published = summary
        }
        new TakeFinishReport(RecordedHistoryFixtures.recordedBy(persistence)).finish(completed as TaskOutcome.Completed,
                CONTEXT, 'gnomish/PROJ-7', TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE), VirtualTimeRetries.terminalWrite())
        published
    }

    // Scenario: verification/verification-hardening / Lint warnings do not block
    // FR6: the stage proceeds on its one attempt, as a passing check leaves it, and the recorded
    //     result carries the severity the stage declared
    def "an advisory shell check failing with three findings lets the stage proceed without burning its attempt"() {
        when:
        def paused = run(Severity.ADVISORY, LINT_FAIL, AdvancementMode.MANUAL)
        def passing = run(Severity.ADVISORY, new Verdict.Pass(null, []), AdvancementMode.MANUAL)

        then: 'the one-attempt stage passed: no attempt burned, the round recorded as passed'
        paused instanceof TaskOutcome.Paused
        paused.finalState().attemptsUsed() == passing.finalState().attemptsUsed()
        paused.finalState().attempts()*.result() == [AttemptRecord.Result.PASSED]

        and: 'the recorded result carries the severity the stage declared, and its three findings'
        paused.finalState().attempts()[0].checkResults()*.severity() == [Severity.ADVISORY]
        paused.finalState().attempts()[0].checkResults()[0].verdict() == LINT_FAIL
    }

    // Scenario: verification/verification-hardening / Lint warnings do not block
    // UX2: the report a take publishes at a checkpoint lists the three findings tagged advisory,
    //     and nothing in it reads as a failure
    def "the checkpoint report published to the tracker lists the three findings tagged advisory"() {
        given:
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Working(INSTANCE.value()))
        String published = null

        when:
        def paused = run(Severity.ADVISORY, LINT_FAIL, AdvancementMode.MANUAL) as TaskOutcome.Paused
        new TakePauseExit(RecordedHistoryFixtures.recordedBy(persistence)).finish(paused, CONTEXT, 'gnomish/PROJ-7',
                TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE), VirtualTimeRetries.terminalWrite())

        then:
        1 * tracker.park(REF, ParkReason.CHECKPOINT, _ as String) >> { TaskRef ref, ParkReason reason, String report ->
            published = report
        }
        advisoryLines(published) == ADVISORY_LINES
        published.contains('0 checks passed, 1 advisory')
        !published.contains('checks failed')
    }

    // Scenario: verification/verification-hardening / Lint warnings do not block
    // UX2, FR24: a run that completes publishes its finish report, and the advisory findings are on it,
    //     although the completed state the engine ends on carries no round
    def "the finish report of a completed run lists the three findings tagged advisory"() {
        when:
        def completed = run(Severity.ADVISORY, LINT_FAIL)
        def published = finishReport(completed)

        then:
        completed.finalState().attempts().isEmpty()
        advisoryLines(published) == ADVISORY_LINES
    }

    // Scenario: verification/verification-hardening / An earlier stage's advisory note reaches the finish report
    // FR24, UX2: the note of a stage the pipeline advanced past is listed under that stage's round
    def "an advisory note of a stage that is not the last reaches the finish report under that stage's round"() {
        when:
        def completed = run(Severity.ADVISORY, LINT_FAIL, AdvancementMode.AUTO, ['build'])
        def lines = finishReport(completed).readLines()

        then: 'both stages are listed, each with its round, and the notes hang under the lint round'
        completed instanceof TaskOutcome.Completed
        int lintAt = lines.indexOf('  Stage lint:')
        int buildAt = lines.indexOf('  Stage build:')
        0 <lintAt && lintAt <buildAt
        lines[lintAt + 1].startsWith('    Round 0: passed')
        lines.subList(lintAt + 2, buildAt)*.trim() == ADVISORY_LINES
        lines[buildAt + 1].startsWith('    Round 0: passed (no checks')
    }

    // FR6: the same failure under the default severity still blocks — one attempt, burned and exhausted
    def "the same failure from a blocking check burns the attempt and escalates"() {
        when:
        def outcome = run(Severity.BLOCKING, LINT_FAIL)

        then:
        outcome instanceof TaskOutcome.Escalated
        outcome.finalState().attemptsUsed() == 1
    }
}
