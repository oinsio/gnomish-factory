package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.tracker.InstanceId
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
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import spock.lang.Specification

/**
 * The tracker half of a green external check's audit trail (NFR-O2 of add-sandbox-core): a check
 * that passed with the platform's run URL in its verdict is listed in the finish report the take
 * publishes, so a reviewer reaches the authoritative run from the tracker. The adapter half — the
 * poll returning that URL — is {@code GithubWorkflowRunVerdictWireMockSpec}'s.
 *
 * <p>The history is the one the real engine records: the round of the stage that passed is in the
 * persisted round commit, and the completed state the engine ends on carries none (FR24, design D5
 * as amended 2026-12-05 of harden-verification-integrity), so the report reads the record.
 *
 * <p>Implements NFR-O2 of add-sandbox-core; FR24 of harden-verification-integrity.
 */
class TakeFinishReportRunUrlSpec extends Specification {

    static final TaskRef REF = new TaskRef('PROJ-1')
    static final InstanceId INSTANCE = new InstanceId('gnomish', 'ab12cd')
    static final String RUN_URL = 'https://github.com/acme/widgets/actions/runs/7'
    static final TaskContext CONTEXT =
    new TaskContext('PROJ-1', UntrustedText.tracker('Fix the widget'), UntrustedText.tracker('body'), [])

    Tracker tracker = Mock()

    /** A one-stage pipeline whose one external check passes carrying {@link #RUN_URL}, run by the real engine. */
    private static TaskOutcome run(InMemoryAttemptPersistence persistence) {
        def check = VerifyChecks.external('ci', 'acme-ci', Duration.ZERO, Duration.ZERO, VerifyCheck.TimeoutClass.QUALITY)
        def stage = new StageDefinition('build', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'm', [:]),
        'instructions.md', [check], new AutonomyLimits(1), AdvancementMode.AUTO)
        def executor = new ScriptedExecutor()
        executor.scripted << ExecutionResult.completed(ExecutorUsage.none(),
                new ToolTrace(new AttemptKey('PROJ-1', 'build', 0), []), [])
        def ports = new EnginePorts(
                CheckRouting.of(executor, new ScriptedCheckRounds(), new ScriptedCheckRounds(),
                new ScriptedCheckRounds([new Verdict.Pass(RUN_URL, [])])),
                new RecordingEventListener(), persistence, VirtualTimeEquipment.on(new VirtualClock()),
                RoundIdentity.inPlace())
        new Engine().run(new PipelineDefinition('1', new AutonomyLimits(5), [stage]), CONTEXT,
        TaskState.atStageStart('build'), new FakeWorkspace(), ports)
    }

    // Scenario: verification/github-external-check / A green check is auditable from the tracker
    def "NFR-O2: the finish comment surfaces the run URL a passing external check carried"() {
        given: 'a run whose one round passed an external check carrying the run URL'
        def persistence = new InMemoryAttemptPersistence()
        def completed = run(persistence) as TaskOutcome.Completed
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Working(INSTANCE.value()))
        String published = null

        when:
        new TakeFinishReport(RecordedHistoryFixtures.recordedBy(persistence)).finish(completed, CONTEXT,
                'gnomish/PROJ-1', TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE), VirtualTimeRetries.terminalWrite())

        then:
        1 * tracker.finish(REF, _ as String) >> { TaskRef ref, String summary ->
            published = summary
        }

        and: 'the completed state carries no round, and the report lists the recorded one with its URL'
        completed.finalState().attempts().isEmpty()
        published.readLines().any { it.trim().endsWith(' passed: ' + RUN_URL) }
    }
}
