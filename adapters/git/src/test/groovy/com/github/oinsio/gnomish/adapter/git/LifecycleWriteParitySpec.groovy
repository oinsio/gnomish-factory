package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.CheckpointApprovalRefusedException
import com.github.oinsio.gnomish.app.port.LifecycleRefusal
import com.github.oinsio.gnomish.app.port.ResumedWriteRefusedException
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.app.port.git.TaskRecord
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.MismatchCause
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.UnhonouredLine
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.gitobjects.CommitIdentity
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR14, G7 of model-task-run-aggregate (design D17, task 9.1): a lifecycle write asks the task run
 * what its event changes. Each event is applied through {@code TaskRepository.apply} on both media
 * — the host worktree ({@link GitTaskRepository}) and the bare objects ({@link
 * GitObjectsTaskRepository}) — over one real bare origin both start from, so the two lands are the
 * same commit content by construction: {@link LifecycleWrite} decides, each medium only lands. The
 * spec is the identity spec D17 names for the declared pair of the two repositories.
 */
class LifecycleWriteParitySpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'PROJ-1'
    static final String HEAD = 'refs/heads/gnomish/PROJ-1'
    static final String REGISTER = 'refs/gnomish-factory/PROJ-1'
    static final BasePin PIN = new BasePin('base', BaseRefKind.BRANCH, BaseRule.EXPLICIT_ARGUMENT)
    static final Clock CLOCK = Clock.fixed(Instant.ofEpochSecond(1_700_000_000L), ZoneOffset.UTC)
    static final TaskContext CONTEXT = new TaskContext(TASK, UntrustedText.tracker('t'), UntrustedText.tracker('b'), [])
    static final Position.AwaitingApproval GATE = new Position.AwaitingApproval('implement')
    static final EscalationReport EARLIER = new EscalationReport.AttemptsExhausted(3)
    static final EscalationReport LATER = new EscalationReport.AttemptsExhausted(5)
    static final EscalationReport QUESTION = new EscalationReport.DecisionNeeded(UntrustedText.agent('Ship it?'),
    ConsultOptions.ofGnome([UntrustedText.agent('yes')]))
    static final Decision REPLY = new Decision('ship it', 'implement', 'alice', Instant.parse('2026-12-18T10:00:00Z'),
    DecisionScope.TASK)
    static final RecordedOutcome ABORTED = new RecordedOutcome.Aborted('PROJ-1/implement/0', UntrustedText.subprocess('disk full'))

    static StageDefinition stage(String name, AdvancementMode mode) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [
            VerifyChecks.builtin('files_exist', [:])
        ], new AutonomyLimits(5), mode)
    }

    static final PipelineDefinition PIPELINE = new PipelineDefinition('1', new AutonomyLimits(5), [
        stage('implement', AdvancementMode.MANUAL),
        stage('verify', AdvancementMode.AUTO)
    ])

    static TaskState atStage() {
        StartStates.at('implement')
    }

    static TaskState atGate() {
        new TaskState(GATE, new StageVisit(2, VisitOpening.ADVANCED), 0, [], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 0)
    }

    static RunCommand end(RecordedOutcome outcome, TrackerWrite write = TrackerWrite.OWED) {
        new RunCommand.End(outcome, write)
    }

    @TempDir
    Path tempDir

    Path origin
    int indexes

    Path seed

    def setup() {
        seed = initWorkingRepo(tempDir, 'seed')
        Files.writeString(seed.resolve('a.txt'), 'first')
        commitAll(seed, 'init')
        origin = initBareRepo(tempDir, 'origin.git')
        addRemote(seed, 'origin', origin.toString())
        gitOutput(seed, 'push', 'origin', 'HEAD:refs/heads/base')
    }

    /** One persistence medium of one task: its repository, and the repository its refs live in. */
    static final class Medium {
        final String name
        final Path repo
        final Closure<TaskLifecycleStore> open

        Medium(String name, Path repo, Closure<TaskLifecycleStore> open) {
            this.name = name
            this.repo = repo
            this.open = open
        }

        TaskLifecycleStore repository() {
            open.call()
        }
    }

    /**
     * The host medium: the clone origin's base was pushed from, so the two media start from the one
     * commit; its task worktree under the registered clone.
     */
    private Medium host() {
        Path clone = seed
        def registered = RegisteredCloneFixture.registered(tempDir.resolve('home'), clone)
        def medium = new Medium('host', clone, {
            new GitTaskRepository(new GitProcessRunner(), registered, ClaimEpochSource.NONE, CLOCK)
        })
        medium.repository().createTask(CONTEXT, TaskStart.commit(clone, 'HEAD'), PIN, initial)
        medium
    }

    private TaskState initial

    /** The object medium: bare-object commits in origin itself. */
    private Medium objects(GitRunner runner = new GitProcessRunner()) {
        def medium = new Medium('objects', origin, {
            objectsRepository(runner)
        })
        medium.repository().createTask(CONTEXT, TaskStart.commit(origin, 'refs/heads/base'), PIN, initial)
        medium
    }

    private GitObjectsTaskRepository objectsRepository(GitRunner runner = new GitProcessRunner()) {
        new GitObjectsTaskRepository(
                GitObjects.open(origin, Files.createDirectories(tempDir.resolve("index-${indexes++}"))), runner, origin,
                new CommitIdentity('gnomish-factory', 'gnomish-factory@localhost'), CLOCK, ClaimEpochSource.NONE)
    }

    /** Both media, each with a task started at {@code state} and the outcome {@code recorded} landed through apply. */
    private List<Medium> both(TaskState state, RecordedOutcome recorded = null) {
        initial = state
        def media = [host(), objects()]
        if (recorded != null) {
            media.each {
                assert it.repository().apply(TASK, end(recorded)) instanceof RunChange.Applied
            }
        }
        media
    }

    private String show(Medium medium, String file) {
        gitOutput(medium.repo, 'show', "${HEAD}:.gnomish-task/${file}")
    }

    private String rev(Medium medium, String ref) {
        gitOutput(medium.repo, 'rev-parse', ref)
    }

    private String subject(Medium medium) {
        gitOutput(medium.repo, 'log', '-1', '--format=%s', HEAD)
    }

    private TaskRecord record(Medium medium) {
        TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(show(medium, 'task.json'))))
    }

    private TaskState state(Medium medium) {
        StateJsonMapper.fromDto(StateJsonMapper.readDto(UntrustedText.branchDocument(show(medium, 'state.json'))))
    }

    // Scenario: git/git-task-persistence / Both media land the same documents for one event
    def "FR14: #event lands one commit with the same task.json, state.json and subject on both media"() {
        given:
        def media = both(start, recorded)
        def before = media.collect { rev(it, HEAD) }

        when:
        def answers = media.collect { it.repository().apply(TASK, command) }

        then: 'each medium landed one commit over the one it read, branch and register together'
        media.withIndex().every { Medium medium, int i ->
            gitOutput(medium.repo, 'rev-parse', HEAD + '^') == before[i] && rev(medium, REGISTER) == rev(medium, HEAD)
        }

        and: 'both answered the same applied run'
        answers.every { it instanceof RunChange.Applied }
        answers[0] == answers[1]

        and: 'the two commits carry the same documents under the same subject, the one of the event'
        show(media[0], 'task.json') == show(media[1], 'task.json')
        show(media[0], 'state.json') == show(media[1], 'state.json')
        media.every { subject(it) == ServiceCommitMessages.subject(lifecycle) }

        and: 'the documents are the run the event left'
        def run = (answers[0] as RunChange.Applied).run()
        media.every { record(it).run(state(it)) == run }

        where:
        event | start | recorded | command | lifecycle
        'a reply on an escalation' | atStage() | new RecordedOutcome.Escalated(QUESTION) | Replies.returned(REPLY, RuleFreeLaw.DEFINITION) | TaskLifecycleEvent.RESUMED
        'a bare return of a spent limit' | atStage() | new RecordedOutcome.Escalated(EARLIER) | new RunCommand.ReturnWithoutReply() | TaskLifecycleEvent.RESUMED
        'a bare return of an abort' | atStage() | ABORTED | new RunCommand.ReturnWithoutReply() | TaskLifecycleEvent.RESUMED
        "an arbiter's decision" | atStage() | null | new RunCommand.ArbiterDecided(REPLY, RuleFreeLaw.DEFINITION) | TaskLifecycleEvent.RESUMED
        'an approval' | atGate() | new RecordedOutcome.Paused('implement') | new RunCommand.Approve(GATE, PIPELINE) | TaskLifecycleEvent.APPROVED
        'a reply that approves a gate' | atGate() | new RecordedOutcome.Paused('implement') | Replies.returned(REPLY, PIPELINE) | TaskLifecycleEvent.RESUMED
        'an escalated outcome' | atStage() | null | end(new RecordedOutcome.Escalated(EARLIER)) | TaskLifecycleEvent.ESCALATED
        'a paused outcome' | atGate() | null | end(new RecordedOutcome.Paused('implement')) | TaskLifecycleEvent.PAUSED
        'a completed outcome' | atStage() | null | end(new RecordedOutcome.Completed()) | TaskLifecycleEvent.COMPLETED
        'an aborted outcome' | atStage() | null | end(ABORTED) | TaskLifecycleEvent.ABORTED
        'an outcome that owes no tracker write' | atStage() | null | end(new RecordedOutcome.Escalated(EARLIER), TrackerWrite.NONE) | TaskLifecycleEvent.ESCALATED
    }

    // Scenario: git/git-task-persistence / Both media land the same documents for one event
    def "FR14: an event that clears an outcome removes the consumed requests in its commit, an outcome event keeps them"() {
        given: 'a parked task whose registered commit carries a request under decisions/'
        initial = atStage()
        def medium = objects()
        medium.repository().apply(TASK, end(new RecordedOutcome.Escalated(EARLIER)))
        plantRequest(medium)

        when: 'an outcome is recorded again, then the task is returned'
        medium.repository().apply(TASK, end(new RecordedOutcome.Escalated(LATER)))
        def kept = requests(medium)
        medium.repository().apply(TASK, new RunCommand.ReturnWithoutReply())

        then:
        kept == [
            '.gnomish-task/decisions/request.json'
        ]
        requests(medium).isEmpty()
    }

    /** Lands a request file under decisions/ on origin's task branch, branch and register together. */
    private void plantRequest(Medium medium) {
        Path work = tempDir.resolve('plant-' + System.nanoTime())
        seedClone(tempDir, origin.toString(), work)
        gitOutput(work, 'checkout', '-B', 'gnomish/PROJ-1', 'origin/gnomish/PROJ-1')
        Files.createDirectories(work.resolve('.gnomish-task/decisions'))
        Files.writeString(work.resolve('.gnomish-task/decisions/request.json'), '{}')
        commitAll(work, 'request')
        gitOutput(work, 'push', 'origin', 'HEAD:' + HEAD, 'HEAD:' + REGISTER)
    }

    private List<String> requests(Medium medium) {
        gitOutput(medium.repo, 'ls-tree', '-r', '--name-only', HEAD).readLines().findAll {
            it.startsWith('.gnomish-task/decisions/')
        }
    }

    // Scenario: git/git-task-persistence / A refused event writes nothing
    def "FR14: #event is refused on the #mediumName medium, naming what the tip records, and no ref moves"() {
        given:
        initial = start
        def medium = mediumName == 'host' ? host() : objects()
        if (recorded != null) {
            medium.repository().apply(TASK, end(recorded))
        }
        def head = rev(medium, HEAD)
        def register = rev(medium, REGISTER)
        def read = record(medium).run(state(medium))
        def named = LifecycleRefusal.of(TASK, read, (read.handle(command) as RunChange.Refused).refusal(), command)
        def logs = LogCaptureSupport.attach(CheckpointApprovalCheck)

        when:
        medium.repository().apply(TASK, command)

        then:
        def refused = thrown(Exception)
        refused.class == refusal
        refused.message.contains(names)

        and: 'the refusal is the exception LifecycleRefusal names for the run the write read (D23)'
        refused.class == named.class
        refused.message == named.message

        and: 'no commit landed and neither ref moved'
        rev(medium, HEAD) == head
        rev(medium, REGISTER) == register

        and: 'an approval refusal is the one catalogued WARN, naming the gate and the tip'
        logs.list.count {
            it.level == Level.WARN
        } == (refusal == CheckpointApprovalRefusedException ? 1 : 0)
        logs.list.findAll { it.level == Level.WARN }.every {
            it.formattedMessage.startsWith(OperatorEvent.CHECKPOINT_APPROVAL_REFUSED.head())
            && it.formattedMessage.contains("'implement'") && it.formattedMessage.contains(names)
        }

        cleanup:
        logs?.detach()

        where:
        [
            mediumName,
            event,
            start,
            recorded,
            command,
            refusal,
            names
        ] << [
            ['host', 'objects'],
            [
                [
                    'a return of a tip that records no outcome',
                    atStage(),
                    null,
                    new RunCommand.ReturnWithoutReply(),
                    ResumedWriteRefusedException,
                    'no outcome to consume'
                ],
                [
                    'an approval away from its gate',
                    atStage(),
                    null,
                    new RunCommand.Approve(GATE, PIPELINE),
                    CheckpointApprovalRefusedException,
                    'AtStage[name=implement]'
                ],
                [
                    'a reply on an outcome that is no escalation',
                    atStage(),
                    ABORTED,
                    Replies.returned(REPLY, RuleFreeLaw.DEFINITION),
                    ResumedWriteRefusedException,
                    'records the outcome Aborted'
                ],
                [
                    'a reply at a gate whose signal line gives no signal',
                    atGate(),
                    new RecordedOutcome.Paused('implement'),
                    Replies.returned(REPLY, new UnhonouredLine.OfSignal('Signal: go-back'), PIPELINE),
                    ResumedWriteRefusedException,
                    'records the outcome Paused'
                ],
                [
                    "an arbiter's decision while an outcome is recorded",
                    atStage(),
                    new RecordedOutcome.Escalated(EARLIER),
                    new RunCommand.ArbiterDecided(REPLY, RuleFreeLaw.DEFINITION),
                    ResumedWriteRefusedException,
                    'records the outcome Escalated'
                ]
            ]
        ].combinations().collect { m, row -> [m] + row }
    }

    // Scenario: git/git-task-persistence / A refused event writes nothing
    def "FR14: a bare return of a question lands nothing on the #mediumName medium and the question is asked again"() {
        given:
        initial = atStage()
        def medium = mediumName == 'host' ? host() : objects()
        medium.repository().apply(TASK, end(new RecordedOutcome.Escalated(QUESTION)))
        def head = rev(medium, HEAD)

        expect:
        medium.repository().apply(TASK, new RunCommand.ReturnWithoutReply()) == new RunChange.StillAsked(QUESTION)
        rev(medium, HEAD) == head
        rev(medium, REGISTER) == head

        where:
        mediumName << ['host', 'objects']
    }

    // FR15 of add-signal-transitions: the reply is recorded nowhere, and the tip stays the park it was
    def "FR15: a #act of a gate whose stage left the law lands nothing on the #mediumName medium and is answered as the mismatch"() {
        given:
        initial = atGate()
        def medium = mediumName == 'host' ? host() : objects()
        medium.repository().apply(TASK, end(new RecordedOutcome.Paused('implement')))
        def head = rev(medium, HEAD)

        expect:
        medium.repository().apply(TASK, command) ==
                new RunChange.Mismatched(new EscalationReport.PipelineMismatch(new MismatchCause.StaleStage(UntrustedText.branchDocument('implement'))))
        rev(medium, HEAD) == head
        rev(medium, REGISTER) == head

        where:
        [mediumName, act, command] << [
            ['host', 'objects'],
            [
                [
                    'bare approval',
                    new RunCommand.Approve(GATE, WITHOUT_GATE)
                ],
                [
                    'reply',
                    Replies.returned(REPLY, WITHOUT_GATE)
                ]
            ]
        ].combinations().collect { m, row -> [m] + row }
    }

    /** A law the stage of the gate left. */
    static final PipelineDefinition WITHOUT_GATE = new PipelineDefinition('1', PIPELINE.stages().last().limits(), [PIPELINE.stages().last()])

    // Scenario: git/git-task-persistence / An event is decided on the commit it replaces
    def "FR14: on the #mediumName medium an event is decided on the commit the write reads, not on the caller's earlier read"() {
        given: 'a parked task a caller has read'
        initial = atStage()
        def medium = mediumName == 'host' ? host() : objects()
        medium.repository().apply(TASK, end(new RecordedOutcome.Escalated(EARLIER)))
        def callersRead = record(medium).run(state(medium))

        and: 'another writer returns the task with a reply, moving the branch'
        medium.repository().apply(TASK, Replies.returned(REPLY, RuleFreeLaw.DEFINITION))
        def moved = rev(medium, HEAD)

        expect: 'the run the caller read would have admitted a bare return'
        callersRead.handle(new RunCommand.ReturnWithoutReply()) instanceof RunChange.Applied

        when: 'the caller applies its bare return'
        medium.repository().apply(TASK, new RunCommand.ReturnWithoutReply())

        then: 'the write decided on the tip it read, which records no outcome: refused, nothing landed'
        def refused = thrown(ResumedWriteRefusedException)
        refused.message.contains('no outcome to consume')
        rev(medium, HEAD) == moved
        rev(medium, REGISTER) == moved

        where:
        mediumName << ['host', 'objects']
    }

    // Scenario: git/git-task-persistence / An event is decided on the commit it replaces
    def "FR14: a write whose read commit is replaced before its ref transaction lands nothing"() {
        given: 'a parked task, one writer held once it has read the pair, another free'
        initial = atStage()
        objects().repository().apply(TASK, end(new RecordedOutcome.Escalated(EARLIER)))
        def gate = new HeldAfterPairRead(new GitProcessRunner(), REGISTER)
        def held = objectsRepository(gate)
        def free = objectsRepository()

        when: 'the held writer reads the parked run; the free one returns the task with a reply; the held one goes on'
        def heldRun = start {
            held.apply(TASK, new RunCommand.ReturnWithoutReply())
        }
        gate.awaitRead()
        free.apply(TASK, Replies.returned(REPLY, RuleFreeLaw.DEFINITION))
        def landed = gitOutput(origin, 'rev-parse', HEAD)
        gate.release()
        def loss = outcomeOf(heldRun)

        then: 'the held write lost the compare-and-swap of its ref transaction and moved nothing'
        loss instanceof GitTaskRepositoryException
        loss.message.contains('tip moved concurrently')
        gitOutput(origin, 'rev-parse', HEAD) == landed
        gitOutput(origin, 'rev-parse', REGISTER) == landed
        gitOutput(origin, 'log', '-1', '--format=%s', HEAD) == ServiceCommitMessages.subject(TaskLifecycleEvent.RESUMED)
    }

    private static FutureTask<Object> start(Closure<Object> step) {
        def task = new FutureTask<Object>({ step.call() } as Callable<Object>)
        Thread.ofPlatform().start(task)
        task
    }

    private static Object outcomeOf(FutureTask<Object> task) {
        try {
            task.get(30, TimeUnit.SECONDS)
        } catch (ExecutionException e) {
            e.cause
        }
    }

    // Scenario: git/git-task-persistence / The last escalation is carried by the run on both media
    def "FR14: #ended after a return leaves #kept as the last escalation on both media"() {
        given: 'a task parked by an escalation, then returned'
        def media = both(atStage(), new RecordedOutcome.Escalated(EARLIER))
        media.each {
            assert it.repository().apply(TASK, new RunCommand.ReturnWithoutReply()) instanceof RunChange.Applied
        }

        when:
        media.each { it.repository().apply(TASK, end(outcome)) }

        then:
        media.every {
            record(it).lastEscalation() == last && record(it).outcome() == outcome
        }
        show(media[0], 'task.json') == show(media[1], 'task.json')

        where:
        ended | outcome | last | kept
        'a completed outcome' | new RecordedOutcome.Completed() | EARLIER | 'the earlier report'
        'an aborted outcome' | ABORTED | EARLIER | 'the earlier report'
        'a paused outcome' | new RecordedOutcome.Paused('implement') | EARLIER | 'the earlier report'
        'an escalated outcome' | new RecordedOutcome.Escalated(LATER) | LATER | 'its own report'
    }

    // Scenario: git/git-task-persistence / An outcome the run already records lands no commit
    def "FR14: #outcome recorded again with the same mark lands no commit on the #mediumName medium"() {
        given:
        initial = atStage()
        def medium = mediumName == 'host' ? host() : objects()
        medium.repository().apply(TASK, end(outcome))
        def head = rev(medium, HEAD)
        def recorded = record(medium).run(state(medium))

        expect: 'the run is answered unchanged and no ref moves'
        medium.repository().apply(TASK, end(outcome)) == new RunChange.Unchanged(recorded)
        rev(medium, HEAD) == head
        rev(medium, REGISTER) == head

        and: 'the same outcome with another mark is a change of the run'
        medium.repository().apply(TASK, end(outcome, TrackerWrite.NONE)) instanceof RunChange.Applied
        gitOutput(medium.repo, 'rev-parse', HEAD + '^') == head

        where:
        [mediumName, outcome] << [
            ['host', 'objects'],
            [
                new RecordedOutcome.Escalated(EARLIER),
                new RecordedOutcome.Completed(),
                new RecordedOutcome.Paused('implement')
            ]
        ].combinations()
    }

    // Scenario: git/git-task-persistence / An outcome the run already records lands no commit
    def "FR14: an outcome whose wire form does not keep every field lands no commit on the #mediumName medium when the tip carries its document"() {
        given: 'a park on a check whose index task.json does not carry, so the run read back is not the run recorded'
        initial = atStage()
        def medium = mediumName == 'host' ? host() : objects()
        def outcome = new RecordedOutcome.Escalated(new EscalationReport.CannotVerify(new CheckRef(2, UntrustedText.factory('tests')),
                UntrustedText.agent('no runner'), UntrustedText.agent('details')))
        medium.repository().apply(TASK, end(outcome))
        def head = rev(medium, HEAD)
        def recorded = record(medium).run(state(medium))

        expect: 'the record differs from the command, the document does not'
        recorded.outcome() != outcome

        and: 'the run read is answered unchanged and no ref moves'
        medium.repository().apply(TASK, end(outcome)) == new RunChange.Unchanged(recorded)
        rev(medium, HEAD) == head
        rev(medium, REGISTER) == head

        where:
        mediumName << ['host', 'objects']
    }

    // Scenario: git/git-task-persistence / Both media land the same documents for one event
    def "FR14: on the #mediumName medium an approval (#approval) and a bare return each write their INFO line after the commit"() {
        given:
        initial = atGate()
        def medium = mediumName == 'host' ? host() : objects()
        medium.repository().apply(TASK, end(new RecordedOutcome.Paused('implement')))
        def approvals = LogCaptureSupport.attach(CheckpointApprovalCheck)
        def returns = LogCaptureSupport.attach(ResumedWriteCheck)

        when: 'the gate opens, the next stage parks, and the task is returned'
        medium.repository().apply(TASK, command)
        medium.repository().apply(TASK, end(new RecordedOutcome.Escalated(EARLIER)))
        medium.repository().apply(TASK, new RunCommand.ReturnWithoutReply())

        then:
        approvals.list*.formattedMessage == [
            "checkpoint approved for task ${TASK}: the gate after stage 'implement' is open, position now AtStage[name=verify]".toString()
        ]
        returns.list*.formattedMessage == [
            "resumed write for task ${TASK}: the recorded Escalated outcome is consumed, position now AtStage[name=verify]".toString()
        ]

        cleanup:
        approvals?.detach()
        returns?.detach()

        where:
        mediumName | approval | command
        'host' | 'bare' | new RunCommand.Approve(GATE, PIPELINE)
        'objects' | 'bare' | new RunCommand.Approve(GATE, PIPELINE)
        'host' | 'with a reply' | Replies.returned(REPLY, PIPELINE)
        'objects' | 'with a reply' | Replies.returned(REPLY, PIPELINE)
    }

    // Design D16 of add-signal-transitions: away from a gate the decision commit has no line of its own
    def "FR14: a reply on an escalation writes no approval line"() {
        given:
        initial = atStage()
        def medium = objects()
        medium.repository().apply(TASK, end(new RecordedOutcome.Escalated(QUESTION)))

        expect:
        LogCaptureSupport.capture(CheckpointApprovalCheck, Level.INFO) {
            medium.repository().apply(TASK, Replies.returned(REPLY, RuleFreeLaw.DEFINITION))
        }.isEmpty()
    }

    def "FR14: an aborted outcome on the object medium carries the registered state.json, not a range above it"() {
        given: 'a task whose branch carries a state.json above its register'
        initial = atStage()
        def medium = objects()
        def registered = show(medium, 'state.json')
        Path work = tempDir.resolve('above')
        seedClone(tempDir, origin.toString(), work)
        gitOutput(work, 'checkout', '-B', 'gnomish/PROJ-1', 'origin/gnomish/PROJ-1')
        Files.writeString(work.resolve('.gnomish-task/state.json'), '{"edited": true}')
        commitAll(work, 'gnome edit')
        gitOutput(work, 'push', 'origin', 'HEAD:' + HEAD)

        when:
        def answer = medium.repository().apply(TASK, end(ABORTED))

        then:
        answer instanceof RunChange.Applied
        show(medium, 'state.json') == registered
        record(medium).outcome() == ABORTED
    }
}
