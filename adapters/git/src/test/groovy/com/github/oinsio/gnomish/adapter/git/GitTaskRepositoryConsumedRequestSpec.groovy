package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException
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
import com.github.oinsio.gnomish.domain.engine.fake.PassPipelines
import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR14 of make-checkpoint-gate-durable: each of the host medium's three outcome-clearing writes
 * removes {@code .gnomish-task/decisions/} in its own commit, and a tip without the directory
 * writes as before. The bare-object twin is {@link GitObjectsTaskRepositoryConsumedRequestSpec}.
 */
class GitTaskRepositoryConsumedRequestSpec extends Specification implements BareGitRepoFixture {

    private static final Position.AwaitingApproval GATE = new Position.AwaitingApproval('implement')

    private static final String REQUEST = '.gnomish-task/decisions/implement-a0-0123abcd.json'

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

    /** At the gate, its passing round recorded — the state a passing {@code manual} round leaves. */
    private static TaskState gated() {
        new TaskState(GATE, StageVisit.first(), 0, [
            AttemptRecords.of(0, AttemptRecord.Result.PASSED, Instant.EPOCH, [],
            ExecutorUsage.none(), [], Stop.none())
        ], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
    }

    /** At the stage, one quality failure burned — the state an exhausted round leaves. */
    private static TaskState atStage() {
        new TaskState(new Position.AtStage('implement'), StageVisit.first(), 1, [
            AttemptRecords.of(0, AttemptRecord.Result.QUALITY_FAILURE, Instant.EPOCH, [],
            ExecutorUsage.none(), [], Stop.none())
        ], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
    }

    /**
     * A tip the event {@code kind} admits: an approval a pause at its gate, a return an escalation
     * at the stage, an arbiter's decision a run in progress with no outcome.
     */
    private void parked(String kind) {
        def state = kind == 'approval' ? gated() : atStage()
        repository.createTask(new TaskContext('PROJ-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), []),
        TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), state)
        switch (kind) {
            case 'approval':
                repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Paused(state, FinalContextFixture.ANY, 'implement')), TrackerWrite.NONE))
                break
            case 'arbiter decision':
                break
            default:
                repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(state, FinalContextFixture.ANY,
                new EscalationReport.AttemptsExhausted(1))), TrackerWrite.NONE))
        }
    }

    /** Commits a request onto the tip, as a harvested round that asked would have left it. */
    private void requestOnTip() {
        Files.createDirectories(worktree().resolve(REQUEST).parent)
        Files.writeString(worktree().resolve(REQUEST), '{"question":"which?"}')
        runner.run(worktree(), 'add', '-A')
        runner.run(worktree(), 'commit', '-m', 'round asked')
    }

    private void write(String kind) {
        def decision = new Decision('proceed', 'implement', 'op', null, DecisionScope.TASK)
        switch (kind) {
            case 'decision':
                repository.apply('PROJ-1', Replies.returned(decision, RuleFreeLaw.DEFINITION))
                break
            case 'arbiter decision':
                repository.apply('PROJ-1', new RunCommand.ArbiterDecided(decision, RuleFreeLaw.DEFINITION))
                break
            case 'approval':
                repository.apply('PROJ-1', new RunCommand.Approve(GATE, PassPipelines.gated('implement')))
                break
            case 'resumed write':
                repository.apply('PROJ-1', new RunCommand.ReturnWithoutReply())
                break
            default:
                throw new IllegalArgumentException(kind)
        }
    }


    private Path worktree() {
        registeredClone.worktrees().resolve('PROJ-1')
    }

    private boolean tipCarriesDecisions() {
        !runner.run(worktree(), 'ls-tree', '-r', '--name-only', 'HEAD', '--', '.gnomish-task/decisions')
                .stdout().isBlank()
    }

    private int commitCount() {
        runner.run(worktree(), 'rev-list', '--count', 'HEAD').stdout().forParsing().trim() as int
    }

    private String tipFiles() {
        runner.run(worktree(), 'ls-tree', '-r', '--name-only', 'HEAD').stdout().forParsing()
    }

    // Scenario: git/git-task-persistence / Every visit-opening commit removes the decision requests
    def "FR14: #kind removes decisions/ in its own commit, the tip before it still carries it"() {
        given:
        parked(kind)
        requestOnTip()
        assert tipCarriesDecisions()
        def before = commitCount()

        when:
        write(kind)

        then: 'one commit: the outcome-clearing write and the removal together'
        commitCount() == before + 1
        !tipCarriesDecisions()
        !Files.exists(worktree().resolve(REQUEST))

        and: 'the tip before the write still holds the request — the removal is the write, nothing earlier'
        !runner.run(worktree(), 'ls-tree', '-r', '--name-only', 'HEAD~1', '--', '.gnomish-task/decisions')
                .stdout().isBlank()

        and: 'nothing is left staged or dirty under decisions/ for a later commit to pick up'
        runner.run(worktree(), 'status', '--porcelain').stdout().isBlank()

        where:
        kind << [
            'decision',
            'arbiter decision',
            'approval',
            'resumed write'
        ]
    }

    // Scenario: git/git-task-persistence / Every visit-opening commit removes the decision requests
    def "FR14: #kind over a tip without decisions/ writes unchanged — one commit, the same envelope"() {
        given:
        parked(kind)
        def before = commitCount()
        def filesBefore = tipFiles()

        when:
        write(kind)

        then:
        commitCount() == before + 1
        tipFiles() == filesBefore
        !tipCarriesDecisions()

        where:
        kind << [
            'decision',
            'arbiter decision',
            'approval',
            'resumed write'
        ]
    }

    def "FR14: #kind leaves no request the worktree held uncommitted, tracked-modified or untracked"() {
        given: 'a committed request modified in the worktree, and a second one never committed'
        parked(kind)
        requestOnTip()
        Files.writeString(worktree().resolve(REQUEST), '{"question":"edited"}')
        Files.writeString(worktree().resolve(REQUEST).resolveSibling('stray.json'), '{}')

        when:
        write(kind)

        then:
        !tipCarriesDecisions()
        runner.run(worktree(), 'status', '--porcelain').stdout().isBlank()

        where:
        kind << [
            'decision',
            'arbiter decision',
            'approval',
            'resumed write'
        ]
    }

    // FR5 of add-signal-transitions (design D22 as amended): what a forced staging adds, the removal drops
    def "FR14: #kind leaves no request an ignore rule hides, on the tip or on disk"() {
        given:
        parked(kind)
        requestOnTip()
        def hidden = worktree().resolve(REQUEST).resolveSibling('stray.json')
        Files.writeString(hidden, '{}')
        Files.writeString(worktree().resolve('.gitignore'), '.gnomish-task/\n')

        when:
        write(kind)

        then:
        !tipCarriesDecisions()
        !Files.exists(hidden)
        runner.run(worktree(), 'status', '--porcelain', '--ignored').stdout().isBlank()

        where:
        kind << [
            'decision',
            'arbiter decision',
            'approval',
            'resumed write'
        ]
    }

    def "FR5: a task whose project ignores the state directory starts with its envelope on the tip"() {
        given:
        new File(cloneDir.toFile(), '.gitignore').text = '.gnomish-task/\n'
        runner.run(cloneDir, 'add', '.gitignore')
        runner.run(cloneDir, 'commit', '-m', 'ignore')

        when:
        parked('arbiter decision')

        then:
        tipFiles().readLines().containsAll([
            '.gnomish-task/state.json',
            '.gnomish-task/task.json'
        ])
    }

    def "FR5: a lifecycle write whose staging of the state directory git refuses fails naming the command, and lands nothing"() {
        given:
        parked('decision')
        def before = commitCount()
        repository = new GitTaskRepository(new OneStepAnswers(runner, { List a ->
            a.take(2) == ['add', '-f']
        }, GitCommandResult.of(1, '', 'fatal: refused\n')), registeredClone, ClaimEpochSource.NONE, new VirtualClock())

        when:
        write('decision')

        then:
        def failure = thrown(GitTaskRepositoryException)
        failure.message.contains('git add -f -- .gnomish-task')
        failure.message.contains('fatal: refused')
        commitCount() == before
    }
}
