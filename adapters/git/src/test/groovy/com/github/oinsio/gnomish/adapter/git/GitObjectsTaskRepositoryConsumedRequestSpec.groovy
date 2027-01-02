package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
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
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.gitobjects.CommitIdentity
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR14 of make-checkpoint-gate-durable: each of the bare-object medium's three outcome-clearing
 * writes drops {@code .gnomish-task/decisions/} from the tree of its own commit, and a tip without
 * the directory writes as before. The host twin is {@link GitTaskRepositoryConsumedRequestSpec}.
 */
class GitObjectsTaskRepositoryConsumedRequestSpec extends Specification implements BareGitRepoFixture {

    private static final BasePin PIN = new BasePin('base', BaseRefKind.BRANCH, BaseRule.EXPLICIT_ARGUMENT)

    private static final String REF = 'refs/heads/gnomish/PROJ-1'

    private static final Position.AwaitingApproval GATE = new Position.AwaitingApproval('implement')

    @TempDir
    Path tempDir

    Path bareDir
    GitObjectsTaskRepository repository

    def setup() {
        Path work = initWorkingRepo(tempDir, 'seed-work')
        Files.writeString(work.resolve('a.txt'), 'first')
        commitAll(work, 'init')
        bareDir = initBareRepo(tempDir, 'origin.git')
        addRemote(work, 'origin', bareDir.toString())
        gitOutput(work, 'push', 'origin', 'HEAD:refs/heads/base')
        repository = new GitObjectsTaskRepository(
                GitObjects.open(bareDir, Files.createDirectories(tempDir.resolve('index'))), new GitProcessRunner(), bareDir,
                new CommitIdentity('gnomish-factory', 'gnomish-factory@localhost'),
                Clock.fixed(Instant.ofEpochSecond(1_700_000_000L), ZoneOffset.UTC),
                ClaimEpochSource.NONE)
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
        TaskStart.commit(bareDir, 'refs/heads/base'), PIN, state)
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

    /** Pushes a request onto the tip through a throwaway clone, as a harvested round that asked would. */
    private void requestOnTip() {
        Path work = tempDir.resolve('edit-' + System.nanoTime())
        seedClone(tempDir, bareDir.toString(), work)
        gitOutput(work, 'checkout', '-B', 'gnomish/PROJ-1', 'origin/gnomish/PROJ-1')
        Path request = work.resolve('.gnomish-task/decisions/implement-a0-0123abcd.json')
        Files.createDirectories(request.parent)
        Files.writeString(request, '{"question":"which?"}')
        commitAll(work, 'round asked')
        gitOutput(work, 'push', 'origin', 'HEAD:' + REF)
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


    private String files(String rev) {
        gitOutput(bareDir, 'ls-tree', '-r', '--name-only', rev)
    }

    private boolean carriesDecisions(String rev) {
        files(rev).readLines().any { it.startsWith('.gnomish-task/decisions/') }
    }

    private int commitCount() {
        gitOutput(bareDir, 'rev-list', '--count', REF) as int
    }

    // Scenario: git/git-task-persistence / Every visit-opening commit removes the decision requests
    // Scenario: git/git-task-persistence / The consumed request leaves with the answer
    def "FR14: #kind drops decisions/ from its own commit's tree, the tip before it still carries it"() {
        given:
        parked(kind)
        requestOnTip()
        assert carriesDecisions(REF)
        def before = commitCount()

        when:
        write(kind)

        then: 'one commit: the outcome-clearing write and the removal together'
        commitCount() == before + 1
        !carriesDecisions(REF)
        carriesDecisions(REF + '~1')

        and: 'only the request left: the envelope and the work tree stay'
        files(REF).readLines().toSet() == files(REF + '~1').readLines().findAll {
            !it.startsWith('.gnomish-task/decisions/')
        }.toSet()

        where:
        kind << [
            'decision',
            'arbiter decision',
            'approval',
            'resumed write'
        ]
    }

    // Scenario: git/git-task-persistence / Every visit-opening commit removes the decision requests
    def "FR14: #kind over a tip without decisions/ writes unchanged — one commit, the same tree paths"() {
        given:
        parked(kind)
        def before = commitCount()
        def filesBefore = files(REF)

        when:
        write(kind)

        then:
        commitCount() == before + 1
        files(REF) == filesBefore
        !carriesDecisions(REF)

        where:
        kind << [
            'decision',
            'arbiter decision',
            'approval',
            'resumed write'
        ]
    }
}
