package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR17 of model-task-run-aggregate (design D20, "What a kept guard is merged against"): the state
 * files of a task's own history, read through the one walk {@link TaskStateWalk} that {@code gnomish
 * usage} reads too, on a real clone — and the identities {@link TipRecordedDenials} answers from
 * the tip and that history after a return emptied the round list. A history that cannot be listed
 * is empty, never a failure.
 */
class TaskStateHistorySpec extends Specification implements UsageHistoryFixture, FailingSubcommandGitFixture {

    @TempDir
    Path tempDir

    static final String START = '0123456789abcdef0123456789abcdef'

    def setup() {
        setupUsageHistoryFixture()
    }

    private void createTask(String taskId) {
        taskRepository().createTask(new TaskContext(taskId, UntrustedText.tracker('T'), UntrustedText.tracker('B'), []),
        TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
    }

    /** A failed round of {@code implement} whose record carries the denial numbered {@code at}. */
    private static AttemptRecord roundDenying(String taskId, int round, String at) {
        AttemptRecords.identified(taskId, 'implement', RoundToken.of('0' * 40), round, AttemptRecord.Result.QUALITY_FAILURE,
                Instant.parse('2026-09-05T09:00:00Z'), [], ExecutorUsage.none(), [
                    new Denial(new Finding('egress denied: paste.example.com:443', null, null), new DenialIdentity(START, at))
                ], Stop.none())
    }

    /** The identities of the denials every round record of {@code states} carries, in walk order. */
    private static List<DenialIdentity> roundIdentities(List states) {
        states.collectMany {
            it.attempts()
        }.collectMany {
            it.denials()
        }.collect {
            new DenialIdentity(it.identity().source(), it.identity().at())
        }.unique()
    }

    def "the history lists the state file of each state-touching commit of the task, oldest first"() {
        given:
        createTask('PROJ-1')
        def first = StartStates.at('implement').recordQualityFailure(roundDenying('PROJ-1', 0, '3'), ExecutorVersions.none())
        persistRound('PROJ-1', first, 'implement', 0)
        def second = first.recordQualityFailure(roundDenying('PROJ-1', 1, '4'), ExecutorVersions.none())
        persistRound('PROJ-1', second, 'implement', 1)

        when:
        def states = TaskStateHistory.of(runner, cloneDir, 'PROJ-1').states().get()

        then: 'the creation commit, then the two rounds'
        states*.attempts()*.size() == [0, 1, 2]
        roundIdentities(states) == [
            new DenialIdentity(START, '3'),
            new DenialIdentity(START, '4')
        ]
    }

    // D20: after the return's commit the tip records no round, and the history still does
    def "after a resumed commit emptied the round list, the parked round's denial is still recorded"() {
        given:
        createTask('PROJ-2')
        def parked = StartStates.at('implement').recordQualityFailure(roundDenying('PROJ-2', 0, '3'), ExecutorVersions.none())
        persistRound('PROJ-2', parked, 'implement', 0)
        def repository = taskRepository()
        repository.apply('PROJ-2', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(parked, FinalContextFixture.ANY,
                new EscalationReport.AttemptsExhausted(1))), TrackerWrite.NONE))
        repository.apply('PROJ-2', new RunCommand.ReturnWithoutReply())
        def tip = RefTipSource.at(runner, cloneDir, 'PROJ-2', TaskBranchRefs.head('PROJ-2'))

        expect: 'the tip alone no longer records it'
        new TipRecordedDenials().recorded(tip, {
            -> Optional.of([])
        } as TaskStateHistory).isEmpty()

        and: 'the tip and the history do'
        new TipRecordedDenials().recorded(tip, TaskStateHistory.of(runner, cloneDir, 'PROJ-2')) ==
                [
                    new DenialIdentity(START, '3')
                ] as Set
    }

    def "a task no register names has no history"() {
        expect:
        TaskStateHistory.of(runner, cloneDir, 'PROJ-NONE').states().isEmpty()
    }

    // D20: best-effort — a listing git refuses is no history, and the merge keeps the tip's
    def "a history whose listing git refuses is empty"() {
        given:
        createTask('PROJ-3')
        persistRound('PROJ-3', StartStates.at('implement').recordQualityFailure(roundDenying('PROJ-3', 0, '3'),
                ExecutorVersions.none()), 'implement', 0)
        def failing = new GitProcessRunner(gitFailingOn(tempDir, 'log').toString())

        expect:
        TaskStateHistory.of(failing, cloneDir, 'PROJ-3').states().isEmpty()
    }

    def "a commit whose state file cannot be read is skipped, and the commits after it still count"() {
        given:
        createTask('PROJ-4')
        def worktree = worktreeFor('PROJ-4')
        def stateJson = worktree.resolve('.gnomish-task').resolve('state.json')
        stateJson.toFile().text = '{ not json'
        runner.run(worktree, 'add', '-A')
        runner.run(worktree, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit', '-m', 'broken state')
        persistRound('PROJ-4', StartStates.at('implement').recordQualityFailure(roundDenying('PROJ-4', 0, '5'),
                ExecutorVersions.none()), 'implement', 0)

        when:
        def states = TaskStateHistory.of(runner, cloneDir, 'PROJ-4').states().get()

        then: 'the creation commit and the round; the broken commit contributed nothing'
        states*.attempts()*.size() == [0, 1]
        roundIdentities(states) == [
            new DenialIdentity(START, '5')
        ]
    }

    // FR15 of add-git-workflow: the cleanup commit deletes state.json, so it is listed and absent
    def "the cleanup commit, carrying no state file, contributes nothing"() {
        given:
        createTask('PROJ-5')
        def failed = StartStates.at('implement').recordQualityFailure(roundDenying('PROJ-5', 0, '6'), ExecutorVersions.none())
        persistRound('PROJ-5', failed, 'implement', 0)
        def repository = taskRepository()
        repository.apply('PROJ-5', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(failed, FinalContextFixture.ANY)), TrackerWrite.OWED))
        repository.finishCleanup('PROJ-5')

        when:
        def states = TaskStateHistory.of(runner, cloneDir, 'PROJ-5').states().get()

        then: 'the creation commit and the round: the cleanup commit, listed for its deletion, added none'
        states*.attempts()*.size() == [0, 1]
        roundIdentities(states) == [
            new DenialIdentity(START, '6')
        ]
    }
}
