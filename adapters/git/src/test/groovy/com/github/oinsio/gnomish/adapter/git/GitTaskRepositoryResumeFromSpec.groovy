package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.ResumedWriteRefusedException
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent
import com.github.oinsio.gnomish.app.port.git.TaskRecord
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.*
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR7, FR8, NFR-O1, NFR-R2 of make-checkpoint-gate-durable: the host medium's resumed write — one
 * worktree commit that replaces {@code state.json} with the reset and clears the park in
 * {@code task.json}, refused when the tip records no outcome. The bare-object twin is
 * {@link GitObjectsTaskRepositoryResumeFromSpec}.
 */
class GitTaskRepositoryResumeFromSpec extends Specification implements BareGitRepoFixture {

    private static final EscalationReport EXHAUSTED = new EscalationReport.AttemptsExhausted(1)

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

    /** The state an exhausted stage parks with: one burned quality failure on record. */
    private static TaskState exhausted() {
        StartStates.at('implement').recordQualityFailure(AttemptRecords.of(
                        0, AttemptRecord.Result.QUALITY_FAILURE, Instant.EPOCH, [],
                        ExecutorUsage.none(), [], Stop.none()), ExecutorVersions.none())
    }

    private void started() {
        repository.createTask(new TaskContext('PROJ-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), []),
        TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), exhausted())
    }

    /** A task branch whose tip records an {@code escalated} park owing a tracker write. */
    private void parked() {
        started()
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(exhausted(), FinalContextFixture.ANY, EXHAUSTED)), TrackerWrite.OWED))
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

    // Scenario: git/git-task-persistence / Resumed write clears the outcome with the reset
    def "FR7: the resumed write is one commit carrying the reset state and the cleared park"() {
        given:
        parked()
        def before = commitCount()
        def contextBefore = tipRecord().context()
        def logs = LogCaptureSupport.attach(ResumedWriteCheck)

        when:
        repository.apply('PROJ-1', new RunCommand.ReturnWithoutReply())

        then: 'exactly one commit, labelled as a resumed visit'
        commitCount() == before + 1
        runner.run(worktree(), 'log', '-1', '--format=%s').stdout().forParsing().trim() ==
                ServiceCommitMessages.subject(TaskLifecycleEvent.RESUMED)

        and: 'state.json is the reset handed in'
        tipState() == exhausted().resumed()

        and: 'task.json: outcome cleared, marker false, the last escalation and the decisions kept'
        def record = tipRecord()
        record.outcome() == null
        !record.trackerWritePending()
        record.lastEscalation() == EXHAUSTED
        record.context() == contextBefore

        and: 'NFR-O1: one INFO line naming the task, the consumed outcome and the stage'
        logs.list.size() == 1
        logs.list[0].level == Level.INFO
        logs.list[0].formattedMessage.contains('PROJ-1')
        logs.list[0].formattedMessage.contains('Escalated')
        logs.list[0].formattedMessage.contains('implement')

        cleanup:
        logs.detach()
    }

    // Scenario: git/git-task-persistence / Resumed write on a cleared outcome refuses
    // Scenario: lifecycle/task-branch-contract / A stale resumed write refuses
    def "FR7: a resumed write over a tip with no recorded outcome refuses and writes nothing"() {
        given: 'a task mid-visit: started, nothing parked'
        started()
        def before = commitCount()
        def stateBefore = tipState()
        def logs = LogCaptureSupport.attach(ResumedWriteCheck)

        when:
        repository.apply('PROJ-1', new RunCommand.ReturnWithoutReply())

        then:
        def refused = thrown(ResumedWriteRefusedException)
        refused.message.contains('PROJ-1')

        and: 'no commit, the state as it was, and no line of its own (the caller decides)'
        commitCount() == before
        tipState() == stateBefore
        logs.list.empty

        cleanup:
        logs.detach()
    }

    // Scenario: lifecycle/task-branch-contract / A stale resumed write refuses
    def "NFR-R2: a repeated resumed write finds the tip it already moved and refuses"() {
        given:
        parked()
        repository.apply('PROJ-1', new RunCommand.ReturnWithoutReply())
        def before = commitCount()

        when:
        repository.apply('PROJ-1', new RunCommand.ReturnWithoutReply())

        then:
        thrown(ResumedWriteRefusedException)
        commitCount() == before
        tipState() == exhausted().resumed()
    }

    def "FR7: a paused park recorded at its stage is consumed with its state kept as recorded"() {
        given:
        started()
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Paused(exhausted(), FinalContextFixture.ANY, 'implement')), TrackerWrite.NONE))
        assert tipRecord().outcome() instanceof RecordedOutcome.Paused

        when:
        repository.apply('PROJ-1', new RunCommand.ReturnWithoutReply())

        then:
        tipRecord().outcome() == null
        tipState() == exhausted()
    }
}
