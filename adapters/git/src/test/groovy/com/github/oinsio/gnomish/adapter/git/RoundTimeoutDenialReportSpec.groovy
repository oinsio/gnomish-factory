package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.git.BranchStateResult
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.Engine
import com.github.oinsio.gnomish.domain.engine.EnginePorts
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.CheckRouting
import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedCheckRounds
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualSleeper
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.status.LawReadings
import com.github.oinsio.gnomish.status.RecordedTaskReport
import com.github.oinsio.gnomish.status.json.StatusReportJsonMapper
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * M1 of fix-denial-attribution-durability, the chain closed end to end: a round killed on its
 * round timeout after the guard blocked an egress attempt puts that denial in front of the
 * reviewer in BOTH documents — {@code task.json} on the task branch and the {@code status.json}
 * a reader renders from it — while {@code attemptsUsed} and the attempt history stay exactly as
 * a round that never closed leaves them.
 *
 * <p>This is the scenario the change exists for (proposal U1): before it, the denials of a
 * round that hung mid-exfiltration were drained and written to the factory's own log only, so
 * the one gnome a reviewer most needs to see reported nothing but the hang.
 *
 * <p>The kill is modelled as the executor reporting a {@code failed/infrastructure} result for
 * the round-timeout failure, carrying the drained denials — which is exactly what the agent
 * adapter does on that path (FR7 of define-executor-contract); that the real round reports it
 * this way is pinned by {@code FailedRoundDenialSpec} in {@code :adapters:agent}, a module this one deliberately
 * takes no edge to. What is asserted here is the rest of the chain: engine escalation → task
 * branch → both rendered documents.
 *
 * <p>Implements FR1, FR2, NFR-O1, UX1, M1 of fix-denial-attribution-durability.
 */
class RoundTimeoutDenialReportSpec extends Specification implements BareGitRepoFixture, RegisteredBranchFixture {

    private static final String TASK_ID = 'manual-20260716-143502-t1'

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    def mapper = new StatusReportJsonMapper()

    Path cloneDir
    RegisteredClone registeredClone

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'clone')
        new File(cloneDir.toFile(), 'a.txt').text = 'first'
        runner.run(cloneDir, 'add', 'a.txt')
        runner.run(cloneDir, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit', '-m', 'init')
        registeredClone = RegisteredCloneFixture.registered(tempDir.resolve('home'), cloneDir)
    }

    // Scenario: observability/status-report / A hung round's blocked exfiltration is visible
    // Scenario: sandbox/sandbox-egress / Denied exfiltration attempt of a hung round reaches the report
    def "M1: a round killed on its round timeout shows its egress denial under the escalation in both documents"() {
        given: 'a round the guard blocked, then the round timeout killed before it could close'
        def denial = Denial.unidentified(new Finding(
                        'egress denied: paste.example.com:443', 'paste.example.com:443/upload', 'kind=http method=POST'))
        def context = new TaskContext(TASK_ID, UntrustedText.tracker('Fix flaky OrderServiceSpec'), UntrustedText.tracker('body'), [])

        when: 'the engine runs that round and parks the task on the branch'
        def outcome = runRoundKilledBy(killed('round timed out after PT15M', [denial]), context)
        def repository = new GitTaskRepository(runner, registeredClone, ClaimEpochSource.NONE, new VirtualClock())
        repository.createTask(context, TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('build'))
        repository.apply(TASK_ID, new RunCommand.End(RecordedOutcome.of(outcome), TrackerWrite.OWED))
        registerTip(cloneDir, TASK_ID)

        then: 'the escalation carries the denial, and the killed round burned no attempt (FR1)'
        def report = (outcome as TaskOutcome.Escalated).report() as EscalationReport.CannotExecute
        report.denials() == [denial]
        outcome.finalState().attemptsUsed() == 0
        outcome.finalState().attempts().isEmpty()

        and: 'task.json on the branch carries it under lastEscalation, with the denied host, path and method'
        def taskJson = committedTaskJson()
        taskJson.contains('"cannotExecute"')
        taskJson.contains('"denials"')
        taskJson.contains('egress denied: paste.example.com:443')
        taskJson.contains('paste.example.com:443/upload')
        taskJson.contains('kind=http method=POST')

        and: 'status.json rendered from that branch shows the same denial under the same escalation'
        def result = new BranchStateReader(runner, VirtualTimeGitRetries.gitInfrastructure()).read(cloneDir, TASK_ID)
        def found = result as BranchStateResult.Found
        def statusJson = mapper.serialize(RecordedTaskReport.of(found.record(), found.state(), LawReadings.NOT_READ))
        statusJson.contains('"type" : "cannotExecute"')
        statusJson.contains('"message" : "egress denied: paste.example.com:443"')
        statusJson.contains('"location" : "paste.example.com:443/upload"')

        and: 'neither document invented an attempt to hold it (M1)'
        statusJson.contains('"attemptsUsed" : 0')
        statusJson.contains('"attempts" : [ ]')
    }

    /** Runs one stage whose executor dies the way a round-timeout kill leaves it. */
    /** What the agent adapter reports for a round killed on its timeout: failed/infrastructure with its denials. */
    private static ExecutionResult killed(String reason, List<Denial> denials) {
        new ExecutionResult(
                new ExecutionResult.Failed(ExecutionResult.FailureClass.INFRASTRUCTURE, UntrustedText.subprocess(reason), [], null),
                null, ExecutorUsage.none(), new ToolTrace(new AttemptKey(TASK_ID, 'build', 0), []), denials)
    }

    private static TaskOutcome runRoundKilledBy(ExecutionResult reported, TaskContext context) {
        def executor = new ScriptedExecutor([reported])
        def clock = new VirtualClock()
        def ports = new EnginePorts(
                CheckRouting.of(executor, new ScriptedCheckRounds(), new ScriptedCheckRounds(), new ScriptedCheckRounds()), new RecordingEventListener(),
                new InMemoryAttemptPersistence(), VirtualTimeEquipment.on(clock), RoundIdentity.inPlace())
        new Engine().run(
                pipeline(), context, StartStates.at('build'), new FakeWorkspace(), ports) as TaskOutcome
    }

    private String committedTaskJson() {
        registeredClone.worktrees().resolve(TASK_ID).resolve('.gnomish-task').resolve('task.json').toFile().text
    }

    private static PipelineDefinition pipeline() {
        def stage = new StageDefinition('build', 'purpose', [], [],
        new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [
            VerifyChecks.builtin('files_exist', [:])
        ],
        new AutonomyLimits(5), AdvancementMode.AUTO)
        new PipelineDefinition('1', new AutonomyLimits(5), [stage])
    }
}
