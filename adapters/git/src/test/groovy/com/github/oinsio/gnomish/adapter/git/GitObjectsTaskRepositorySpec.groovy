package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.git.state.EgressCursorDto
import com.github.oinsio.gnomish.adapter.git.state.StateJsonDto
import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.adapter.git.state.TaskStateJson
import com.github.oinsio.gnomish.app.port.TrackerWrite
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException
import com.github.oinsio.gnomish.app.port.git.RecordedOutcome
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.gitobjects.CommitIdentity
import com.github.oinsio.gnomish.gitobjects.CommitMetadata
import com.github.oinsio.gnomish.gitobjects.FixtureCommits
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.gitobjects.ObjectId
import com.github.oinsio.gnomish.gitobjects.TreeEdit
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.sandbox.DenialCursor
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.testfixtures.standin.StandIn
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR25/D19 of add-sandbox-core: the sandboxed {@code TaskRepository} realization writes the four
 * lifecycle points as bare-object plumbing commits through {@code gitobjects} — no working copy, no
 * checkout, no hooks — advancing the branch ref with an atomic compare-and-swap. Exercised against a
 * real <em>bare</em> repository, so any accidental checkout or hook execution would be observable.
 */
class GitObjectsTaskRepositorySpec extends Specification implements BareGitRepoFixture {

    @TempDir
    Path tempDir

    /** The pin travelling beside the start commit — metadata only (FR7, FR15). */
    private static final BasePin PIN = new BasePin('base', BaseRefKind.BRANCH, BaseRule.EXPLICIT_ARGUMENT)

    private static final BasePin CONFIGURED_PIN = new BasePin('base', BaseRefKind.BRANCH, BaseRule.CONFIGURED_DEFAULT)

    def runner = new GitProcessRunner()
    Path bareDir
    GitObjectsTaskRepository repository

    def setup() {
        // Seed a bare repo with a base commit at refs/heads/base via a throwaway working clone.
        Path work = initWorkingRepo(tempDir, 'seed-work')
        Files.writeString(work.resolve('a.txt'), 'first')
        commitAll(work, 'init')
        bareDir = initBareRepo(tempDir, 'origin.git')
        addRemote(work, 'origin', bareDir.toString())
        gitOutput(work, 'push', 'origin', 'HEAD:refs/heads/base')

        Path indexDir = tempDir.resolve('index')
        Files.createDirectories(indexDir)
        def gitObjects = GitObjects.open(bareDir, indexDir)
        def identity = new CommitIdentity('gnomish-factory', 'gnomish-factory@localhost')
        def clock = Clock.fixed(Instant.ofEpochSecond(1_700_000_000L), ZoneOffset.UTC)
        repository = new GitObjectsTaskRepository(gitObjects, new GitProcessRunner(), bareDir, identity, clock, ClaimEpochSource.NONE, DenialCursorSource.NONE)
    }

    /** The base's own commit — the caller's single peel, which the port now takes in place of a name. */
    private ObjectId baseCommit() {
        TaskStart.commit(bareDir, 'refs/heads/base')
    }

    private static TaskContext sampleContext() {
        new TaskContext('PROJ-1', UntrustedText.tracker('Fix the thing'), UntrustedText.tracker('Body text'), [])
    }

    private static String refFor(String taskId) {
        'refs/heads/gnomish/' + taskId
    }

    private String readTaskJson(String taskId, String suffix = '') {
        gitOutput(bareDir, 'show', "${refFor(taskId)}${suffix}:.gnomish-task/task.json")
    }

    // Scenario: git/git-task-persistence / Sandboxed lifecycle commits run on bare objects
    def "FR25: createTask creates the branch ref and commits task.json over bare objects, no checkout"() {
        when:
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))

        then: 'the branch ref exists in the bare clone'
        runner.run(bareDir, 'rev-parse', '--verify', refFor('PROJ-1')).exitCode() == 0

        and: 'the commit carries the STARTED lifecycle message'
        gitOutput(bareDir, 'log', '-1', '--format=%s', refFor('PROJ-1')) ==
                ServiceCommitMessages.taskEvent(TaskLifecycleEvent.STARTED)

        and: 'it is authored and committed by the factory identity'
        gitOutput(bareDir, 'log', '-1', '--format=%an <%ae> / %cn <%ce>', refFor('PROJ-1')) ==
                'gnomish-factory <gnomish-factory@localhost> / gnomish-factory <gnomish-factory@localhost>'

        and: 'task.json round-trips the context, with baseCommit = base tip and null outcome'
        def content = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1'))))
        content.context() == sampleContext()
        content.outcome() == null
        content.lastEscalation() == null
        content.baseCommit() == gitOutput(bareDir, 'rev-parse', 'base')

        and: 'the first commit builds on the base commit — the branch descends from it'
        gitOutput(bareDir, 'rev-parse', "${refFor('PROJ-1')}~1") == gitOutput(bareDir, 'rev-parse', 'base')

        and: 'no working copy is ever created in the factory-owned bare git dir'
        !Files.exists(bareDir.resolve('.gnomish-task'))
        Files.exists(bareDir.resolve('HEAD')) && !Files.exists(bareDir.resolve('.git'))
    }

    // FR7 of add-base-ref-resolution: createTask pins the REAL rule that produced the ref, not a
    // stand-in — the ref and the rule land in the STARTED commit's task.json over bare objects too.
    // Scenario: git/git-task-persistence / Creation commit carries the pin
    def "FR7: createTask pins the resolved ref and its rule in the bare-object STARTED commit"() {
        when:
        repository.createTask(sampleContext(), baseCommit(), CONFIGURED_PIN, TaskState.atStageStart('implement'))

        then:
        def content = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1'))))
        content.pin().ref() == 'base'
        content.pin().rule() == BaseRule.CONFIGURED_DEFAULT
    }

    // FR7: the pin is not re-derived on later lifecycle commits — appendDecision and recordOutcome
    // carry the SAME (ref, rule) forward unchanged over bare objects, exactly like the host medium.
    def "FR7: the pin survives appendDecision and recordOutcome unchanged over bare objects"() {
        given:
        repository.createTask(sampleContext(), baseCommit(), CONFIGURED_PIN, TaskState.atStageStart('implement'))

        when:
        repository.appendDecision('PROJ-1', new Decision('proceed', 'implement', 'operator', null, DecisionScope.TASK),
                TaskState.atStageStart('implement'))

        then:
        def afterDecision = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1'))))
        afterDecision.pin().ref() == 'base'
        afterDecision.pin().rule() == BaseRule.CONFIGURED_DEFAULT

        when:
        repository.recordOutcome('PROJ-1', new TaskOutcome.Completed(TaskState.atStageStart('implement'), FinalContextFixture.ANY), TrackerWrite.OWED)

        then:
        def afterOutcome = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1'))))
        afterOutcome.pin().ref() == 'base'
        afterOutcome.pin().rule() == BaseRule.CONFIGURED_DEFAULT
    }

    // FR3 of harden-task-branch-contract: the container-side STARTED commit carries both files
    // too — one bare-object commit with two tree edits, so no kill window freezes a branch
    // holding task.json without the state.json it implies.
    // FR2 of harden-logging-observability, the bare-objects half of the declared pair: the same
    // one-INFO-line-per-transition anchor GitTaskRepository writes on the host medium, so a
    // container-mode task's branch story reads identically to a host-mode one's.
    def "FR2: each bare-object lifecycle transition logs exactly one INFO anchor naming the event"() {
        given:
        def capture = LogCaptureSupport.attach(TaskLifecycleCommitWriter)

        when:
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))
        repository.recordOutcome('PROJ-1', new TaskOutcome.Completed(TaskState.atStageStart('implement'), FinalContextFixture.ANY), TrackerWrite.OWED)

        then:
        def anchors = capture.list.findAll {
            it.formattedMessage.startsWith('task lifecycle commit written')
        }
        anchors.size() == 2
        anchors.every {
            it.level == Level.INFO && it.formattedMessage.contains('PROJ-1')
        }
        anchors[0].formattedMessage.contains("event=${TaskLifecycleEvent.STARTED}")
        anchors[1].formattedMessage.contains("event=${TaskLifecycleEvent.COMPLETED}")

        cleanup:
        capture.detach()
    }

    def "FR3: the bare-object STARTED commit carries the initial state.json beside task.json"() {
        when:
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))

        then: 'one commit carries both files'
        def files = gitOutput(bareDir, 'show', '--name-only', '--format=', refFor('PROJ-1'))
        files.contains('.gnomish-task/task.json')
        files.contains('.gnomish-task/state.json')

        and: 'the recorded state is the pipeline\'s first stage with nothing burned yet'
        def state = StateJsonMapper.fromDto(StateJsonMapper.readDto(UntrustedText.branchDocument(
                        gitOutput(bareDir, 'show', "${refFor('PROJ-1')}:.gnomish-task/state.json"))))
        (state.position() as Position.AtStage).name() == 'implement'
        state.attemptsUsed() == 0
        state.attempts().isEmpty()
    }

    // FR4 of harden-task-branch-contract: the container-side decision is one bare-object commit
    // carrying both envelopes — the answer and the attempt-counter reset it implies.
    // Scenario: git/git-task-persistence / Decision and attempt reset are one commit
    def "FR4: the bare-object decision commit carries the attempt-counter reset"() {
        given: 'a task branch and the state a park recorded, with an attempt burned'
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))
        def before = gitOutput(bareDir, 'rev-list', '--count', refFor('PROJ-1')) as Integer
        def burned = TaskState.atStageStart('implement').recordQualityFailure(AttemptRecords.of(
                        0, AttemptRecord.Result.QUALITY_FAILURE, Instant.EPOCH, [],
                        ExecutorUsage.none(), [], Stop.none()), ExecutorVersions.none())

        when: 'the human answer is appended with the reset it implies'
        repository.appendDecision('PROJ-1', new Decision('proceed', 'implement', 'operator', Instant.EPOCH, DecisionScope.TASK),
                burned.resetAttempts())

        then: 'exactly one commit was added — the two tree edits are one transition'
        (gitOutput(bareDir, 'rev-list', '--count', refFor('PROJ-1')) as Integer) == before + 1

        and: 'that one commit carries the decision and the reset counter together'
        TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1')))).context().decisions().size() == 1
        def state = StateJsonMapper.fromDto(StateJsonMapper.readDto(UntrustedText.branchDocument(
                        gitOutput(bareDir, 'show', "${refFor('PROJ-1')}:.gnomish-task/state.json"))))
        state.attemptsUsed() == 0
        (state.position() as Position.AtStage).name() == 'implement'
    }

    // FR3 of fix-denial-attribution-durability: the round died before its close, so no attempt
    //     record exists to carry its denials — the escalation carries them, and the position that
    //     drain left behind rides the very same lifecycle commit
    // Scenario: git/git-task-persistence / The drained position is committed with the escalation
    def "FR3: a cannotExecute park commits the drained position beside the escalation it delimits"() {
        given: 'a task branch and an environment that read its denial source up to a known position'
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))
        def parking = parkingRepository({
            Optional.of(new DenialCursor('sha256:guard', '2026-09-05T10:00:00.000000001Z'))
        })
        def report = new EscalationReport.CannotExecute(UntrustedText.subprocess('round timed out'),
                [
                    Denial.unidentified(
                            new Finding('egress denied: paste.example.com:443', 'paste.example.com:443/upload', null))
                ])

        when:
        parking.recordOutcome('PROJ-1', new TaskOutcome.Escalated(TaskState.atStageStart('implement'), FinalContextFixture.ANY, report), TrackerWrite.OWED)

        then: 'one commit carries the escalation, its denials, and the position they were read up to'
        def dto = TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1')))
        dto.lastEscalation().denials()*.message() == [
            'egress denied: paste.example.com:443'
        ]
        dto.egressCursor() == new EgressCursorDto('sha256:guard', '2026-09-05T10:00:00.000000001Z')
    }

    // NFR-R1: denial bookkeeping never takes a park down — losing the position costs a re-read
    // Scenario: git/git-task-persistence / An unanswerable cursor never fails the park
    def "NFR-R1: an unanswerable position leaves the escalation cursorless and the park succeeds"() {
        given:
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))
        def parking = parkingRepository({
            throw new IllegalStateException('no environment leased yet')
        })
        def report = new EscalationReport.CannotExecute(UntrustedText.subprocess('round timed out'),
                [
                    Denial.unidentified(
                            new Finding('egress denied: paste.example.com:443', 'paste.example.com:443/upload', null))
                ])
        def logs = LogCaptureSupport.attach(LifecycleEgressCursor)

        when:
        parking.recordOutcome('PROJ-1', new TaskOutcome.Escalated(TaskState.atStageStart('implement'), FinalContextFixture.ANY, report), TrackerWrite.OWED)
        def events = List.copyOf(logs.list)

        then: 'the escalation and its denials are recorded; only the position is missing'
        noExceptionThrown()
        def dto = TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1')))
        dto.lastEscalation().denials().size() == 1
        dto.egressCursor() == null

        and: 'the degraded position is on the operator plane, not buried at DEBUG'
        events.size() == 1
        events[0].level == Level.WARN
        events[0].formattedMessage.startsWith(OperatorEvent.ESCALATION_DENIAL_POSITION_UNREADABLE.head())
        events[0].throwableProxy.message == 'no environment leased yet'

        cleanup:
        logs.detach()
    }

    // FR3: a position may lag the record carrying its denials, never lead it — so a park with no
    //     denials of its own records no position, whatever the environment would answer
    def "FR3: a park that carries no drained denials records no position of its own"() {
        given:
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))
        def parking = parkingRepository({
            Optional.of(new DenialCursor('sha256:guard', '2026-09-05T10:00:00.000000001Z'))
        })

        when: 'a park whose escalation carries nothing the environment drained'
        parking.recordOutcome('PROJ-1', new TaskOutcome.Escalated(TaskState.atStageStart('implement'), FinalContextFixture.ANY, escalation), TrackerWrite.OWED)

        then:
        TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1'))).egressCursor() == null

        where:
        escalation << [
            new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), [
                UntrustedText.agent('yes'),
                UntrustedText.agent('no')
            ]),
            new EscalationReport.CannotExecute(UntrustedText.subprocess('round timed out'), [])
        ]
    }

    // FR5, D8 of fix-denial-attribution-durability: a lifecycle rewrite reads no denial source, so
    //     it has no position of its own — and must not erase the one the tip carries
    // Scenario: git/git-task-persistence / A decision append preserves the cursor
    // Scenario: git/git-task-persistence / A lifecycle rewrite preserves the cursor
    def "FR5: a RESUMED commit carries both envelopes' committed cursors forward"() {
        given: 'a tip whose task.json carries an escalation cursor and whose state.json carries an attempt cursor'
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))
        def parking = parkingRepository({
            Optional.of(new DenialCursor('sha256:guard', '2026-09-05T10:05:00Z'))
        })
        parking.recordOutcome('PROJ-1', new TaskOutcome.Escalated(TaskState.atStageStart('implement'), FinalContextFixture.ANY,
                new EscalationReport.CannotExecute(UntrustedText.subprocess('round timed out'),
                [
                    Denial.unidentified(
                            new Finding('egress denied: paste.example.com:443', 'paste.example.com:443/upload', null))
                ])), TrackerWrite.OWED)
        writeStateCursor('PROJ-1', new EgressCursorDto('sha256:guard', '2026-09-05T10:00:00Z'))

        when: 'the human answer is appended, rewriting both envelopes'
        repository.appendDecision('PROJ-1', new Decision('proceed', 'implement', 'operator', Instant.EPOCH, DecisionScope.TASK),
                TaskState.atStageStart('implement'))

        then: 'both positions survive the rewrite, so the restore still has them to compare'
        TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1'))).egressCursor() ==
                new EgressCursorDto('sha256:guard', '2026-09-05T10:05:00Z')
        StateJsonMapper.readDto(UntrustedText.branchDocument(gitOutput(bareDir, 'show', "${refFor('PROJ-1')}:.gnomish-task/state.json")))
                .egressCursor() == new EgressCursorDto('sha256:guard', '2026-09-05T10:00:00Z')
    }

    // FR10 of add-claim-heartbeat + FR5: clearing the pending marker is a rewrite like any other
    def "FR5: confirmTerminalWrite keeps the escalation cursor it finds at the tip"() {
        given:
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))
        def parking = parkingRepository({
            Optional.of(new DenialCursor('sha256:guard', '2026-09-05T10:05:00Z'))
        })
        parking.recordOutcome('PROJ-1', new TaskOutcome.Escalated(TaskState.atStageStart('implement'), FinalContextFixture.ANY,
                new EscalationReport.CannotExecute(UntrustedText.subprocess('round timed out'),
                [
                    Denial.unidentified(
                            new Finding('egress denied: paste.example.com:443', 'paste.example.com:443/upload', null))
                ])), TrackerWrite.OWED)

        when:
        repository.confirmTerminalWrite('PROJ-1')

        then:
        def dto = TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1')))
        dto.trackerWritePending() == null
        dto.egressCursor() == new EgressCursorDto('sha256:guard', '2026-09-05T10:05:00Z')
    }

    // FR5, D8: a later park has no position of its own — it must carry the tip's forward rather
    //     than blank it, or the resume re-reads denials the branch already records
    def "FR5: a park with nothing to record keeps the escalation cursor already at the tip"() {
        given: 'a tip whose task.json carries a committed escalation cursor'
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))
        parkingRepository({
            Optional.of(new DenialCursor('sha256:guard', '2026-09-05T10:05:00Z'))
        }).recordOutcome('PROJ-1', new TaskOutcome.Escalated(TaskState.atStageStart('implement'), FinalContextFixture.ANY,
        new EscalationReport.CannotExecute(UntrustedText.subprocess('round timed out'),
        [
            Denial.unidentified(
                    new Finding('egress denied: paste.example.com:443', 'paste.example.com:443/upload', null))
        ])), TrackerWrite.OWED)

        when: 'a later park records an escalation that drained nothing'
        parkingRepository(source).recordOutcome('PROJ-1',
                new TaskOutcome.Escalated(TaskState.atStageStart('implement'), FinalContextFixture.ANY, escalation), TrackerWrite.OWED)

        then: 'the committed position stands: this park had none to replace it with'
        TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1'))).egressCursor() ==
                new EgressCursorDto('sha256:guard', '2026-09-05T10:05:00Z')

        where: 'neither a denial-less escalation nor an unanswerable environment erases it'
        scenario | escalation | source
        'a decision request' | new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), [
            UntrustedText.agent('yes'),
            UntrustedText.agent('no')
        ]) |
        ({
            Optional.of(new DenialCursor('sha256:guard', '2026-09-05T11:00:00Z'))
        } as DenialCursorSource)
        'an escalation with no denials' | new EscalationReport.CannotExecute(UntrustedText.subprocess('round timed out'), []) |
        ({
            Optional.of(new DenialCursor('sha256:guard', '2026-09-05T11:00:00Z'))
        } as DenialCursorSource)
        'an environment that cannot answer' | new EscalationReport.CannotExecute(UntrustedText.subprocess('round timed out'), [
            Denial.unidentified(new Finding('egress denied: paste.example.com:443', null, null))
        ]) | ({
            throw new IllegalStateException('no environment leased yet')
        } as DenialCursorSource)
        'an environment holding no position yet' | new EscalationReport.CannotExecute(UntrustedText.subprocess('round timed out'), [
            Denial.unidentified(new Finding('egress denied: paste.example.com:443', null, null))
        ]) | ({
            Optional.empty()
        } as DenialCursorSource)
    }

    /** A repository whose parks read their denial position from {@code source} (FR3). */
    private GitObjectsTaskRepository parkingRepository(DenialCursorSource source) {
        new GitObjectsTaskRepository(
                GitObjects.open(bareDir, Files.createDirectories(tempDir.resolve('index-park-' + System.identityHashCode(source)))), new GitProcessRunner(), bareDir,
                new CommitIdentity('gnomish-factory', 'gnomish-factory@localhost'),
                Clock.fixed(Instant.ofEpochSecond(1_700_000_100L), ZoneOffset.UTC),
                ClaimEpochSource.NONE,
                source)
    }

    /**
     * Stamps an attempt-side cursor into the tip's {@code state.json} the way a sandboxed round's
     * state commit would, without needing a live environment to produce one.
     */
    private void writeStateCursor(String taskId, EgressCursorDto cursor) {
        Path work = tempDir.resolve('cursor-work-' + taskId.toLowerCase())
        seedClone(tempDir, bareDir.toString(), work)
        gitOutput(work, 'checkout', '-B', 'gnomish/' + taskId, 'origin/gnomish/' + taskId)
        Path stateJson = work.resolve('.gnomish-task').resolve('state.json')
        def dto = StateJsonMapper.readDto(UntrustedText.branchDocument(Files.readString(stateJson)))
        Files.writeString(stateJson, TaskStateJson.mapper().writeValueAsString(
                        new StateJsonDto(dto.version(), dto.position(), dto.attemptsUsed(), dto.attempts(), dto.totals(), cursor, null, null, 0)))
        commitAll(work, 'round state')
        // A round's state commit is a closing commit: it lands with its register (design D13).
        gitOutput(work, 'push', 'origin', "HEAD:refs/heads/gnomish/${taskId}", "HEAD:refs/gnomish-factory/${taskId}")
    }

    def "FR25: createTask commit ids are deterministic for fixed metadata"() {
        given: 'a second, identical bare repo seeded from the same base tree'
        Path work2 = initWorkingRepo(tempDir, 'seed-work-2')
        Files.writeString(work2.resolve('a.txt'), 'first')
        commitAll(work2, 'init')
        Path bare2 = initBareRepo(tempDir, 'origin2.git')
        addRemote(work2, 'origin', bare2.toString())
        // Reuse the same base commit object so both repos share an identical base tip.
        assert seedFetch(work2, bareDir.toString(), 'base:base').exitCode() == 0
        gitOutput(work2, 'push', 'origin', 'base:refs/heads/base')
        Path index2 = tempDir.resolve('index2')
        Files.createDirectories(index2)
        def repo2 = new GitObjectsTaskRepository(
                GitObjects.open(bare2, index2), new GitProcessRunner(), bare2,
                new CommitIdentity('gnomish-factory', 'gnomish-factory@localhost'),
                Clock.fixed(Instant.ofEpochSecond(1_700_000_000L), ZoneOffset.UTC),
                ClaimEpochSource.NONE,
                DenialCursorSource.NONE)

        when:
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))
        repo2.createTask(sampleContext(), TaskStart.commit(bare2, 'refs/heads/base'), PIN,
                TaskState.atStageStart('implement'))

        then: 'both branch tips are byte-identical commit objects'
        gitOutput(bareDir, 'rev-parse', refFor('PROJ-1')) == gitOutput(bare2, 'rev-parse', refFor('PROJ-1'))
    }

    // Scenario: git/git-task-persistence / Reading a gnome branch runs nothing
    // Scenario: git/git-task-persistence / Sandboxed lifecycle commits run on bare objects
    def "FR25: createTask never fires a factory-clone hook (bare-object commits bypass hooks)"() {
        given: 'a pre-commit hook that would fail any hook-running commit'
        StandIn.link(Files.createDirectories(bareDir.resolve('hooks')).resolve('pre-commit'), 'hook-refuse')

        when:
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))

        then: 'the commit lands anyway — commit-tree/update-ref run no hooks'
        runner.run(bareDir, 'rev-parse', '--verify', refFor('PROJ-1')).exitCode() == 0
    }

    def "FR25: createTask throws when the branch already exists for the taskId"() {
        given:
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))

        when:
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))

        then:
        thrown(GitTaskRepositoryException)
    }

    // FR15: the start point is a commit the caller already peeled, so the only failure left here is
    // "this clone does not hold that object" — never "that name did not resolve".
    def "FR15: createTask throws when the start-point commit is not in this clone"() {
        when:
        repository.createTask(sampleContext(), TaskStart.ANY, PIN, TaskState.atStageStart('implement'))

        then:
        thrown(GitTaskRepositoryException)
    }

    def "FR25/D9: appendDecision appends to decisions[], resets outcome to null, commits RESUMED"() {
        given: 'a task parked with a non-null outcome'
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))
        repository.recordOutcome('PROJ-1', new TaskOutcome.Paused(TaskState.atStageStart('implement'), FinalContextFixture.ANY, 'implement'), TrackerWrite.OWED)
        def decision = new Decision('proceed to verify', 'implement', 'operator', null, DecisionScope.TASK)

        when:
        repository.appendDecision('PROJ-1', decision, TaskState.atStageStart('implement'))

        then:
        gitOutput(bareDir, 'log', '-1', '--format=%s', refFor('PROJ-1')) ==
                ServiceCommitMessages.taskEvent(TaskLifecycleEvent.RESUMED)

        and:
        def content = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1'))))
        content.context().decisions() == [decision]
        content.outcome() == null
    }

    def "FR25: appendDecision throws when no branch exists for the taskId"() {
        when:
        repository.appendDecision('PROJ-1', new Decision('go', 'implement', 'op', null, DecisionScope.TASK), TaskState.atStageStart('implement'))

        then:
        thrown(GitTaskRepositoryException)
    }

    def "FR25: recordOutcome commits the matching message and content for each outcome variant"() {
        given:
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))

        when:
        repository.recordOutcome('PROJ-1', outcome, TrackerWrite.OWED)

        then: 'the outcome-recording commit is the tip and carries the expected message'
        gitOutput(bareDir, 'log', '-1', "--format=%s", refFor('PROJ-1'))
                == ServiceCommitMessages.taskEvent(expectedEvent)

        and: 'task.json at the tip shows the recorded outcome type — Completed included, since its cleanup is a separate step (FR10 of harden-task-branch-contract)'
        def content = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1'))))
        expectedKind.isInstance(content.outcome())

        where:
        outcome | expectedEvent | expectedKind
        new TaskOutcome.Completed(TaskState.atStageStart('implement'), FinalContextFixture.ANY) | TaskLifecycleEvent.COMPLETED | RecordedOutcome.Completed
        new TaskOutcome.Paused(TaskState.atStageStart('implement'), FinalContextFixture.ANY, 'implement') | TaskLifecycleEvent.PAUSED | RecordedOutcome.Paused
        new TaskOutcome.Escalated(TaskState.atStageStart('implement'), FinalContextFixture.ANY,
                new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), [
                    UntrustedText.agent('yes'),
                    UntrustedText.agent('no')
                ])) | TaskLifecycleEvent.ESCALATED | RecordedOutcome.Escalated
        new TaskOutcome.Aborted(TaskState.atStageStart('implement'), FinalContextFixture.ANY,
                new AttemptKey('PROJ-1', 'implement', 0), UntrustedText.subprocess('boom')) | TaskLifecycleEvent.ABORTED | RecordedOutcome.Aborted
    }

    // Scenario: git/git-task-persistence / Park outcome and marker are one commit
    def "FR25: recordOutcome for Escalated populates lastEscalation and the tracker-write pending marker"() {
        given:
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), [
            UntrustedText.agent('yes'),
            UntrustedText.agent('no')
        ])

        when:
        repository.recordOutcome('PROJ-1', new TaskOutcome.Escalated(TaskState.atStageStart('implement'), FinalContextFixture.ANY, report), TrackerWrite.OWED)

        then:
        def content = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1'))))
        content.lastEscalation() == report
        content.trackerWritePending()
    }

    // Scenario: git/git-task-persistence / Abort outcome needs no environment
    def "FR25: recordOutcome for Aborted leaves the tracker-write pending marker unset, needs no environment"() {
        given:
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))

        when: 'aborting records on the last harvested tip, factory-side, with no environment'
        repository.recordOutcome(
                'PROJ-1',
                new TaskOutcome.Aborted(TaskState.atStageStart('implement'), FinalContextFixture.ANY,
                new AttemptKey('PROJ-1', 'implement', 0), UntrustedText.subprocess('boom')), TrackerWrite.OWED)

        then:
        def content = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1'))))
        !content.trackerWritePending()
        content.outcome() instanceof RecordedOutcome.Aborted
    }

    // FR10 of make-run-headless (design D8): the bare-object twin of the host rule — a park owing
    // no tracker write records its outcome with the marker key absent from the tip, in one commit.
    def "FR10 of make-run-headless: a park owing no tracker write (#event) records no pending marker over bare objects"() {
        given:
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))

        when:
        repository.recordOutcome('PROJ-1', outcome, TrackerWrite.NONE)

        then: 'the tip carries the park and no marker key'
        def dto = TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1')))
        dto.outcome() != null
        dto.trackerWritePending() == null

        and: 'the outcome commit is the only commit the park added'
        gitOutput(bareDir, 'log', '-1', '--format=%s', refFor('PROJ-1')) == ServiceCommitMessages.taskEvent(event)

        where:
        event | outcome
        TaskLifecycleEvent.ESCALATED | new TaskOutcome.Escalated(TaskState.atStageStart('implement'), FinalContextFixture.ANY, new EscalationReport.AttemptsExhausted(3))
        TaskLifecycleEvent.PAUSED | new TaskOutcome.Paused(TaskState.atStageStart('implement'), FinalContextFixture.ANY, 'implement')
    }

    // FR10 of harden-task-branch-contract: the cleanup commit is the destructive last step of the
    // completion sequence, so recordOutcome leaves the envelope in place for the tracker write to
    // follow — the container twin of the host repository's ordering.
    def "FR10: recordOutcome(Completed) leaves the envelope at the tip for finishCleanup to remove"() {
        given:
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))

        when:
        repository.recordOutcome('PROJ-1', new TaskOutcome.Completed(TaskState.atStageStart('implement'), FinalContextFixture.ANY), TrackerWrite.OWED)

        then:
        gitOutput(bareDir, 'ls-tree', refFor('PROJ-1'), '--', '.gnomish-task') != ''
        gitOutput(bareDir, 'log', '-1', '--format=%s', refFor('PROJ-1'))
                == ServiceCommitMessages.taskEvent(TaskLifecycleEvent.COMPLETED)
    }

    // FR10 of harden-task-branch-contract: the park's receipt, container-side.
    def "FR10: confirmTerminalWrite clears the pending marker a park recorded"() {
        given:
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), [
            UntrustedText.agent('yes'),
            UntrustedText.agent('no')
        ])
        repository.recordOutcome('PROJ-1', new TaskOutcome.Escalated(TaskState.atStageStart('implement'), FinalContextFixture.ANY, report), TrackerWrite.OWED)

        when:
        repository.confirmTerminalWrite('PROJ-1')

        then: 'the marker is cleared while the recorded park and its report are preserved verbatim'
        def content = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1'))))
        !content.trackerWritePending()
        content.outcome() instanceof RecordedOutcome.Escalated
        content.lastEscalation() == report
    }

    // FR10 of harden-task-branch-contract: running the destructive step twice equals running it once.
    // FR5 of harden-logging-observability: the second run writes nothing, so a DEBUG line is what
    // tells a reader the recovery ran and found the work already done rather than skipping it.
    // Scenario: git/git-task-persistence / A tip without the state directory is a cleanup no-op
    def "FR10: finishCleanup on an already-cleaned tip changes nothing"() {
        given:
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))
        repository.recordOutcome('PROJ-1', new TaskOutcome.Completed(TaskState.atStageStart('implement'), FinalContextFixture.ANY), TrackerWrite.OWED)
        repository.finishCleanup('PROJ-1')
        def tip = gitOutput(bareDir, 'rev-parse', refFor('PROJ-1'))
        def logs = LogCaptureSupport.attach(GitObjectsTerminalCommits, Level.DEBUG)

        when:
        repository.finishCleanup('PROJ-1')
        def events = List.copyOf(logs.list)

        then:
        gitOutput(bareDir, 'rev-parse', refFor('PROJ-1')) == tip

        and:
        events.size() == 1
        events[0].level == Level.DEBUG
        events[0].formattedMessage.contains('cleanup commit for task PROJ-1 is a no-op')

        cleanup:
        logs.detach()
    }

    // FR10, FR5: the other idempotent tail commit — clearing a pending marker on a tip whose
    // envelope is already gone.
    def "FR5: confirmTerminalWrite on a cleaned tip is a no-op that says so"() {
        given:
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))
        repository.recordOutcome('PROJ-1', new TaskOutcome.Completed(TaskState.atStageStart('implement'), FinalContextFixture.ANY), TrackerWrite.OWED)
        repository.finishCleanup('PROJ-1')
        def tip = gitOutput(bareDir, 'rev-parse', refFor('PROJ-1'))
        def logs = LogCaptureSupport.attach(GitObjectsTerminalCommits, Level.DEBUG)

        when:
        repository.confirmTerminalWrite('PROJ-1')
        def events = List.copyOf(logs.list)

        then:
        gitOutput(bareDir, 'rev-parse', refFor('PROJ-1')) == tip

        and:
        events.size() == 1
        events[0].level == Level.DEBUG
        events[0].formattedMessage.contains('pending-marker clear for task PROJ-1 is a no-op')

        cleanup:
        logs.detach()
    }

    // Scenario: git/git-task-persistence / Clean tip, full history
    // Scenario: git/git-task-persistence / Cleanup works after dispose
    // Scenario: git/git-task-persistence / The cleanup commit is built per mode
    def "FR25/M4: finishCleanup adds the cleanup commit removing .gnomish-task/ from the tip, history preserved"() {
        given: 'a task with an extra lifecycle commit before completion, to prove earlier history stays reachable'
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))
        repository.appendDecision('PROJ-1', new Decision('proceed', 'implement', 'operator', null, DecisionScope.TASK), TaskState.atStageStart('implement'))
        def commitsBefore = commitCount()

        when:
        repository.recordOutcome('PROJ-1', new TaskOutcome.Completed(TaskState.atStageStart('implement'), FinalContextFixture.ANY), TrackerWrite.OWED)
        repository.finishCleanup('PROJ-1')

        then: 'the tip carries no .gnomish-task/ in its tree'
        gitOutput(bareDir, 'ls-tree', refFor('PROJ-1'), '--', '.gnomish-task') == ''

        and: 'the tip is the cleanup commit and its parent is the COMPLETED outcome commit'
        gitOutput(bareDir, 'log', '-1', '--format=%s', refFor('PROJ-1')) == ServiceCommitMessages.cleanup()
        gitOutput(bareDir, 'log', '-1', '--format=%s', "${refFor('PROJ-1')}~1") ==
                ServiceCommitMessages.taskEvent(TaskLifecycleEvent.COMPLETED)

        and: 'the completed task.json is still readable from the parent commit — history preserved'
        def historical = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1', '~1'))))
        historical.outcome() instanceof RecordedOutcome.Completed

        and: 'exactly two commits were appended (outcome + cleanup)'
        commitCount() == commitsBefore + 2
    }

    def "FR25/M4: non-Completed outcomes never add a cleanup commit, .gnomish-task/ stays at the tip"() {
        given:
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))

        when:
        repository.recordOutcome('PROJ-1', outcome, TrackerWrite.OWED)

        then:
        gitOutput(bareDir, 'ls-tree', refFor('PROJ-1'), '--', '.gnomish-task') != ''
        allCommitMessages().every { it != ServiceCommitMessages.cleanup() }

        where:
        outcome << [
            new TaskOutcome.Paused(TaskState.atStageStart('implement'), FinalContextFixture.ANY, 'implement'),
            new TaskOutcome.Escalated(TaskState.atStageStart('implement'), FinalContextFixture.ANY,
            new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), [
                UntrustedText.agent('yes'),
                UntrustedText.agent('no')
            ])),
            new TaskOutcome.Aborted(TaskState.atStageStart('implement'), FinalContextFixture.ANY,
            new AttemptKey('PROJ-1', 'implement', 0), UntrustedText.subprocess('boom')),
        ]
    }

    private int commitCount() {
        gitOutput(bareDir, 'rev-list', '--count', refFor('PROJ-1')) as int
    }

    // FR13 of tighten-spec-contract (design D13): the lifecycle commit lands with its register.
    // Scenario: git/git-task-persistence / The register follows every closing commit
    def "FR13: every bare-object lifecycle commit moves the register with the branch"() {
        when:
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))
        def started = gitOutput(bareDir, 'rev-parse', refFor('PROJ-1'))
        repository.recordOutcome('PROJ-1', new TaskOutcome.Paused(TaskState.atStageStart('implement'), FinalContextFixture.ANY, 'implement'), TrackerWrite.OWED)

        then:
        started != gitOutput(bareDir, 'rev-parse', refFor('PROJ-1'))
        gitOutput(bareDir, 'rev-parse', 'refs/gnomish-factory/PROJ-1') == gitOutput(bareDir, 'rev-parse', refFor('PROJ-1'))
    }

    // Scenario: git/git-task-persistence / A violation's Aborted outcome is built from the registered envelope
    def "FR18: an outcome other than Aborted over a range that fails the judgement lands nothing"() {
        given: 'a registered STARTED, and a commit above it carrying a forged envelope — moved by no factory writer'
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))
        def forged = forgeAboveRegister()

        when:
        repository.recordOutcome('PROJ-1', new TaskOutcome.Paused(TaskState.atStageStart('implement'), FinalContextFixture.ANY, 'implement'), TrackerWrite.OWED)

        then: 'the boundary violation names the commit and says the range was not admitted by this clone'
        def violation = thrown(RoundBoundaryViolationException)
        violation.message.contains(forged)
        violation.message.contains('not admitted by this clone')

        and: 'neither ref moved'
        gitOutput(bareDir, 'rev-parse', refFor('PROJ-1')) == forged
        gitOutput(bareDir, 'rev-parse', 'refs/gnomish-factory/PROJ-1') != forged
    }

    def "FR13, FR18: the Aborted outcome of a refused range stands on the tip and takes its envelope from the register"() {
        given: 'a registered STARTED, and a commit above it forging both envelope files'
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))
        def registered = gitOutput(bareDir, 'rev-parse', 'refs/gnomish-factory/PROJ-1')
        def registeredState = gitOutput(bareDir, 'show', registered + ':.gnomish-task/state.json')
        def forged = forgeAboveRegister()

        when:
        repository.recordOutcome('PROJ-1', new TaskOutcome.Aborted(TaskState.atStageStart('implement'), FinalContextFixture.ANY, new AttemptKey('PROJ-1', 'implement', 0), UntrustedText.factory('range refused')), TrackerWrite.OWED)

        then: 'the outcome commit stands on the tip, and the branch and the register both name it'
        def tip = gitOutput(bareDir, 'rev-parse', refFor('PROJ-1'))
        gitOutput(bareDir, 'rev-parse', tip + '^') == forged
        gitOutput(bareDir, 'rev-parse', 'refs/gnomish-factory/PROJ-1') == tip

        and: 'its envelope is the registered one, rewritten with the outcome'
        !readTaskJson('PROJ-1').contains('forged')
        readTaskJson('PROJ-1').contains('PROJ-1')
        gitOutput(bareDir, 'show', tip + ':.gnomish-task/state.json') == registeredState
    }

    /** A commit above the register forging task.json and state.json, moved by no factory writer. */
    private String forgeAboveRegister() {
        def registered = gitOutput(bareDir, 'rev-parse', 'refs/gnomish-factory/PROJ-1')
        def gitObjects = GitObjects.open(bareDir, tempDir.resolve('index'))
        def who = new CommitIdentity('g', 'g@b.c')
        gitObjects.commit(FixtureCommits.request(refFor('PROJ-1'),
                Optional.of(ObjectId.of(registered)), ObjectId.of(registered),
                [
                    new TreeEdit.PutFile('.gnomish-task/task.json', '{"forged":true}'.bytes),
                    new TreeEdit.PutFile('.gnomish-task/state.json', '{"forged":true}'.bytes)
                ],
                new CommitMetadata(who, Instant.ofEpochSecond(1_700_000_100L), who, Instant.ofEpochSecond(1_700_000_100L), 'wip'))).hex()
    }

    def "FR13: an outcome over a task whose register is gone refuses, naming the register"() {
        given:
        repository.createTask(sampleContext(), baseCommit(), PIN, TaskState.atStageStart('implement'))
        gitOutput(bareDir, 'update-ref', '-d', 'refs/gnomish-factory/PROJ-1')

        when:
        repository.recordOutcome('PROJ-1', new TaskOutcome.Paused(TaskState.atStageStart('implement'), FinalContextFixture.ANY, 'implement'), TrackerWrite.OWED)

        then:
        def failure = thrown(GitTaskRepositoryException)
        failure.message.contains('refs/gnomish-factory/PROJ-1')
    }

    private List<String> allCommitMessages() {
        gitOutput(bareDir, 'log', '--format=%s', refFor('PROJ-1')).readLines()
    }
}
