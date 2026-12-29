package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper
import com.github.oinsio.gnomish.adapter.git.state.StatePositionDto
import com.github.oinsio.gnomish.adapter.git.state.StateVisitDto
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.CheckpointApprovalRefusedException
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent
import com.github.oinsio.gnomish.app.port.git.TaskRecord
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.*
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR3, NFR-O1, NFR-R2 of make-checkpoint-gate-durable: the host medium's approval write — one
 * worktree commit that moves {@code state.json} past the gate and clears the park in
 * {@code task.json}, refused on what the tip shows. The bare-object twin is
 * {@link GitObjectsTaskRepositoryApproveCheckpointSpec}.
 */
class GitTaskRepositoryApproveCheckpointSpec extends Specification implements BareGitRepoFixture {

    private static final Position.AwaitingApproval GATE = new Position.AwaitingApproval('implement')

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    Path cloneDir
    RegisteredClone registeredClone
    GitTaskRepository repository

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'clone')
        new File(cloneDir.toFile(), 'a.txt').text = 'first'
        runner.run(cloneDir, 'add', 'a.txt')
        runner.run(cloneDir, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit', '-m', 'init')
        registeredClone = RegisteredCloneFixture.registered(tempDir.resolve('home'), cloneDir)
        repository = new GitTaskRepository(runner, registeredClone, ClaimEpochSource.NONE, new VirtualClock())
    }

    /** The state a passing {@code manual} round leaves: at the gate, its passing round recorded. */
    private static TaskState gated(Position position = GATE) {
        new TaskState(position, StageVisit.first(), 0, [
            AttemptRecords.of(0, AttemptRecord.Result.PASSED, Instant.EPOCH, [],
            ExecutorUsage.none(), [], Stop.none())
        ], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
    }

    /** What {@code TaskState.approved} yields for {@link #gated}: past the gate, history kept. */
    private static TaskState approved(Position next = new Position.AtStage('verify')) {
        def gate = gated()
        // the approval opens the next visit (D1 of model-task-run-aggregate), so the state it writes
        // records one and reads back as written
        new TaskState(next, gate.visit().next(VisitOpening.APPROVED), gate.attemptsUsed(), gate.attempts(),
                gate.totals(), ExecutorVersions.none(), [], 0)
    }

    private static final EscalationReport EARLIER = new EscalationReport.AttemptsExhausted(3)

    /** A task branch whose tip records {@code state} and a {@code paused} park owing a tracker write. */
    private void parkedAt(TaskState state) {
        repository.createTask(new TaskContext('PROJ-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), []),
        TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), state)
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(state, FinalContextFixture.ANY, EARLIER)), TrackerWrite.NONE))
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Paused(state, FinalContextFixture.ANY, 'implement')), TrackerWrite.OWED))
    }

    private Path worktree() {
        registeredClone.worktrees().resolve('PROJ-1')
    }

    private TaskState tipState() {
        StateJsonMapper.fromDto(StateJsonMapper.readDto(
                        runner.run(worktree(), 'show', 'HEAD:.gnomish-task/state.json').stdout()))
    }

    private TaskRecord tipRecord() {
        TaskJsonMapper.fromDto(TaskJsonMapper.readDto(
                        runner.run(worktree(), 'show', 'HEAD:.gnomish-task/task.json').stdout()))
    }

    private int commitCount() {
        runner.run(worktree(), 'rev-list', '--count', 'HEAD').stdout().forParsing().trim() as int
    }

    // Scenario: git/git-task-persistence / A checkpoint continuation clears the park
    // Scenario: git/git-task-persistence / Approval is one commit past the gate
    def "FR3: the approval is one commit moving state.json past the gate and clearing the park"() {
        given:
        parkedAt(gated())
        def before = commitCount()
        def logs = LogCaptureSupport.attach(CheckpointApprovalCheck)

        when:
        repository.apply('PROJ-1', new RunCommand.Approve(GATE, definition()))

        then: 'exactly one commit, labelled as the approval'
        commitCount() == before + 1
        runner.run(worktree(), 'log', '-1', '--format=%s').stdout().forParsing().trim() ==
                ServiceCommitMessages.subject(TaskLifecycleEvent.APPROVED)

        and: 'state.json is the approved state: past the gate, the attempt history untouched'
        tipState() == approved()

        and: 'task.json: outcome cleared, marker false, the last escalation kept'
        def record = tipRecord()
        record.outcome() == null
        !record.trackerWritePending()
        record.lastEscalation() == EARLIER

        and: 'NFR-O1: one INFO line naming the task and the stage'
        def lines = logs.list
        lines.size() == 1
        lines[0].level == Level.INFO
        lines[0].formattedMessage.contains('PROJ-1')
        lines[0].formattedMessage.contains("'implement'")

        cleanup:
        logs.detach()
    }

    /** The pinned pipeline the approval resolves the gate against: {@code implement}, then {@code verify}. */
    private static PipelineDefinition definition() {
        new PipelineDefinition('1', new AutonomyLimits(5), [
            stageOf('implement', AdvancementMode.MANUAL),
            stageOf('verify', AdvancementMode.AUTO)
        ])
    }

    private static StageDefinition stageOf(String name, AdvancementMode mode) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [
            VerifyChecks.builtin('files_exist', [:])
        ], new AutonomyLimits(5), mode)
    }

    // FR1 of model-task-run-aggregate (design D1): the approval commit opens the next visit,
    // approved, at the stage that follows the gate
    // Scenario: git/git-task-persistence / An approval opens a visit
    def "FR1: the approval commit records the next visit, opened by the approval"() {
        given: 'a gate reached in visit 2, its passing round recorded under it'
        def gate = new TaskState(GATE, new StageVisit(2, VisitOpening.ADVANCED), 0, [
            AttemptRecords.of(0, AttemptRecord.Result.PASSED, Instant.EPOCH, [], ExecutorUsage.none(), [], Stop.none())
            .inVisit(2)
        ], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
        parkedAt(gate)
        def definition = new PipelineDefinition('1', new AutonomyLimits(5),
                [
                    stageOf('implement', AdvancementMode.MANUAL),
                    stageOf('verify', AdvancementMode.AUTO)
                ])

        when:
        repository.apply('PROJ-1', new RunCommand.Approve(GATE, definition))

        then:
        def written = StateJsonMapper.readDto(runner.run(worktree(), 'show', 'HEAD:.gnomish-task/state.json').stdout())
        written.position() == new StatePositionDto.AtStage('atStage', 'verify')
        written.visit() == new StateVisitDto(3, 'approved', null, null, null)
        written.attempts()*.visit() == [2]
    }

    // Scenario: git/git-task-persistence / Approval of a non-gate tip refuses
    // Scenario: lifecycle/task-branch-contract / A stale approval refuses
    def "FR3: an approval of a tip at #tipPosition refuses, writes nothing and names the tip's position"() {
        given:
        parkedAt(gated(tipPosition))
        def before = commitCount()
        def recordBefore = tipRecord()
        def logs = LogCaptureSupport.attach(CheckpointApprovalCheck)

        when:
        repository.apply('PROJ-1', new RunCommand.Approve(GATE, definition()))

        then:
        def refused = thrown(CheckpointApprovalRefusedException)
        refused.actualPosition() == tipPosition

        and: 'NFR-R2: no commit, the park and the position as they were'
        commitCount() == before
        tipState().position() == tipPosition
        tipRecord() == recordBefore
        tipRecord().outcome() instanceof RecordedOutcome.Paused

        and: 'NFR-O1: one catalogued WARN naming the task'
        logs.list.size() == 1
        logs.list[0].level == Level.WARN
        logs.list[0].formattedMessage.startsWith(OperatorEvent.CHECKPOINT_APPROVAL_REFUSED.head())
        logs.list[0].formattedMessage.contains('PROJ-1')

        cleanup:
        logs.detach()

        where:
        tipPosition << [
            new Position.AtStage('implement'),
            new Position.AwaitingApproval('verify'),
            new Position.PipelineEnd()
        ]
    }

    def "NFR-R2: a repeated approval finds the tip it already moved and refuses"() {
        given:
        parkedAt(gated())
        repository.apply('PROJ-1', new RunCommand.Approve(GATE, definition()))
        def before = commitCount()

        when:
        repository.apply('PROJ-1', new RunCommand.Approve(GATE, definition()))

        then:
        thrown(CheckpointApprovalRefusedException)
        commitCount() == before
        tipState() == approved()
    }

    def "FR3: a registered commit without state.json fails the approval with git's own refusal"() {
        given: 'a branch whose registered commit lost its state file'
        parkedAt(gated())
        runner.run(worktree(), 'rm', '-q', '.gnomish-task/state.json')
        runner.run(worktree(), '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit', '-m', 'drop state')
        runner.run(worktree(), 'update-ref', 'refs/gnomish-factory/PROJ-1', 'HEAD')

        when:
        repository.apply('PROJ-1', new RunCommand.Approve(GATE, definition()))

        then:
        def e = thrown(GitTaskRepositoryException)
        e.message.contains('state.json')
    }
}
