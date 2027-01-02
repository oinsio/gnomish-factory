package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.TaskRepository
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.TaskRecord
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.branch.TipRelation
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.PassPipelines
import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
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
 * A later rewrite keeps the list (FR16, NFR-R4 of fix-egress-denial-channel; design D16): every
 * lifecycle rewrite of both writers — the host's worktree commits ({@link GitTaskRepository}) and the
 * container's bare-object commits ({@link GitObjectsTaskRepository}) — over a tip whose {@code
 * task.json} holds interrupted-round denials writes a document holding the same list. The list is
 * seeded by the denials commit itself, over the clone's own {@code .git} on the host too.
 */
class InterruptedDenialsRewriteSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'PROJ-1'
    static final String HEAD = 'refs/heads/gnomish/PROJ-1'
    static final BasePin PIN = new BasePin('base', BaseRefKind.BRANCH, BaseRule.EXPLICIT_ARGUMENT)
    static final Denial DENIAL = new Denial(new Finding('egress denied: paste.example.com:443', null, null),
    new DenialIdentity('0123456789abcdef0123456789abcdef', '7'))
    static final Position.AwaitingApproval GATE = new Position.AwaitingApproval('implement')
    static final TaskState STAGE = StartStates.at('implement')

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    Path cloneDir

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'clone')
        Files.writeString(cloneDir.resolve('a.txt'), 'first')
        commitAll(cloneDir, 'init')
        gitOutput(cloneDir, 'branch', 'base')
    }

    /** The state a passing {@code manual} round leaves: at the gate, its round recorded. */
    private static TaskState gated() {
        new TaskState(GATE, StageVisit.first(), 0, [
            AttemptRecords.of(0, AttemptRecord.Result.PASSED, Instant.EPOCH, [], ExecutorUsage.none(), [], Stop.none())
        ], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
    }

    private TaskRepository writer(String medium) {
        if (medium == 'host') {
            return new GitTaskRepository(runner, RegisteredCloneFixture.registered(tempDir.resolve('home'), cloneDir),
                    ClaimEpochSource.NONE, new VirtualClock())
        }
        bareObjects('container-index')
    }

    private GitObjectsTaskRepository bareObjects(String index) {
        new GitObjectsTaskRepository(GitObjects.open(cloneDir.resolve('.git'), Files.createDirectories(tempDir.resolve(index))),
                runner, cloneDir, new CommitIdentity('gnomish-factory', 'gnomish-factory@localhost'),
                Clock.fixed(Instant.ofEpochSecond(1_700_000_000L), ZoneOffset.UTC), ClaimEpochSource.NONE)
    }

    private List<Denial> tipList() {
        TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(
                        gitOutput(cloneDir, 'show', HEAD + ':.gnomish-task/task.json')))).interruptedRoundDenials()
    }

    // FR16, NFR-R4, D16: the list is carried by type through toDto and by the withers, on both media
    // Scenario: git/git-task-persistence / A later rewrite keeps the list
    def "FR16: the #medium #rewrite over a tip holding the list writes the same list"() {
        given: 'a task parked owing its tracker write, its list holding a denial: at a manual gate, or escalated for a return'
        def repository = writer(medium)
        def returns = rewrite in [
            'decision append',
            'resumed write'
        ]
        def start = returns ? STAGE : gated()
        repository.createTask(new TaskContext(TASK, UntrustedText.tracker('t'), UntrustedText.tracker('b'), []),
        TaskStart.commit(cloneDir, 'refs/heads/base'), PIN, start)
        def park = returns
                ? new TaskOutcome.Escalated(start, FinalContextFixture.ANY, new EscalationReport.AttemptsExhausted(1))
                : new TaskOutcome.Paused(start, FinalContextFixture.ANY, 'implement')
        repository.apply(TASK, new RunCommand.End(RecordedOutcome.of(park), TrackerWrite.OWED))
        assert bareObjects('seed-index').append(TASK, [DENIAL])
        def seeded = gitOutput(cloneDir, 'rev-parse', HEAD)

        when:
        write(repository)

        then: 'the rewrite landed, and its document holds the same list'
        gitOutput(cloneDir, 'rev-parse', HEAD + '^') == seeded
        tipList() == [DENIAL]

        where:
        [medium, rewrite, write] << [
            ['host', 'container'],
            REWRITES.entrySet()
        ].combinations().collect { m, e ->
            [m, e.key, e.value]
        }
    }

    // FR16: the list influences no derived field — the record's other components and the facts the
    //     branch classifier reads are those of the same document without it
    // Scenario: git/git-task-persistence / The list changes no reconstructed field
    def "FR16: two task.json documents differing only in the list reconstruct one task state"() {
        given: 'a parked task, and its task.json with and without a denials list'
        writer('container').createTask(new TaskContext(TASK, UntrustedText.tracker('t'), UntrustedText.tracker('b'), []),
        TaskStart.commit(cloneDir, 'refs/heads/base'), PIN, STAGE)
        bareObjects('seed-index').apply(TASK, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Paused(STAGE, FinalContextFixture.ANY, 'implement')), TrackerWrite.OWED))
        def plain = gitOutput(cloneDir, 'show', HEAD + ':.gnomish-task/task.json')
        assert bareObjects('append-index').append(TASK, [DENIAL])
        def listed = gitOutput(cloneDir, 'show', HEAD + ':.gnomish-task/task.json')
        def state = Optional.of(UntrustedText.branchDocument(gitOutput(cloneDir, 'show', HEAD + ':.gnomish-task/state.json')))

        when:
        def withList = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(listed)))
        def without = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(plain)))
        def facts = { String json ->
            new BranchTipFactsReader().factsFrom(Optional.of(UntrustedText.branchDocument(json)), state, false,
            new TipRelation.AtRegister())
        }

        then: 'every reconstructed component but the list itself is equal'
        withList.interruptedRoundDenials() == [DENIAL]
        new TaskRecord(withList.context(), withList.baseCommit(), withList.createdAt(), withList.outcome(),
                withList.lastEscalation(), withList.trackerWritePending(), withList.pin(), []) == without
        facts(listed) == facts(plain)
    }

    private static final Map<String, Closure> REWRITES = [
        'park record' : { TaskRepository r ->
            r.apply(TASK, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(gated(), FinalContextFixture.ANY,
            new EscalationReport.AttemptsExhausted(1))), TrackerWrite.OWED))
        },
        'abort record' : { TaskRepository r ->
            r.apply(TASK, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Aborted(gated(), FinalContextFixture.ANY,
            new AttemptKey(TASK, 'implement', 0), UntrustedText.factory('killed'))), TrackerWrite.OWED))
        },
        'completion record': { TaskRepository r ->
            r.apply(TASK, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(gated(), FinalContextFixture.ANY)), TrackerWrite.OWED))
        },
        'receipt' : { TaskRepository r ->
            r.confirmTerminalWrite(TASK)
        },
        'decision append' : { TaskRepository r ->
            r.apply(TASK, Replies.returned(new Decision('proceed', 'implement', 'operator', Instant.EPOCH, DecisionScope.TASK), RuleFreeLaw.DEFINITION))
        },
        'approval' : { TaskRepository r ->
            r.apply(TASK, new RunCommand.Approve(GATE, PassPipelines.gated('implement')))
        },
        'resumed write' : { TaskRepository r ->
            r.apply(TASK, new RunCommand.ReturnWithoutReply())
        },
    ]
}
