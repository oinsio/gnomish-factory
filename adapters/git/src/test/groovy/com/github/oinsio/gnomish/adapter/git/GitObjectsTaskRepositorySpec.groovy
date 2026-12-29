package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.adapter.git.state.TaskStateJson
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.gitobjects.CommitIdentity
import com.github.oinsio.gnomish.gitobjects.CommitMetadata
import com.github.oinsio.gnomish.gitobjects.FixtureCommits
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.gitobjects.ObjectId
import com.github.oinsio.gnomish.gitobjects.TreeEdit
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
        repository = new GitObjectsTaskRepository(gitObjects, new GitProcessRunner(), bareDir, identity, clock, ClaimEpochSource.NONE)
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
        repository.createTask(sampleContext(), baseCommit(), PIN, StartStates.at('implement'))

        then: 'the branch ref exists in the bare clone'
        runner.run(bareDir, 'rev-parse', '--verify', refFor('PROJ-1')).exitCode() == 0

        and: 'the commit carries the STARTED lifecycle message'
        gitOutput(bareDir, 'log', '-1', '--format=%s', refFor('PROJ-1')) ==
                ServiceCommitMessages.subject(TaskLifecycleEvent.STARTED)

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
        repository.createTask(sampleContext(), baseCommit(), CONFIGURED_PIN, StartStates.at('implement'))

        then:
        def content = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1'))))
        content.pin().ref() == 'base'
        content.pin().rule() == BaseRule.CONFIGURED_DEFAULT
    }

    // FR7: the pin is not re-derived on later lifecycle commits — a decision and an outcome record
    // carry the SAME (ref, rule) forward unchanged over bare objects, exactly like the host medium.
    def "FR7: the pin survives a decision and an outcome record unchanged over bare objects"() {
        given:
        repository.createTask(sampleContext(), baseCommit(), CONFIGURED_PIN, StartStates.at('implement'))

        when:
        repository.apply('PROJ-1', new RunCommand.ArbiterDecided(new Decision('proceed', 'implement', 'operator', null, DecisionScope.TASK), RuleFreeLaw.DEFINITION))

        then:
        def afterDecision = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1'))))
        afterDecision.pin().ref() == 'base'
        afterDecision.pin().rule() == BaseRule.CONFIGURED_DEFAULT

        when:
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY)), TrackerWrite.OWED))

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
        def capture = LogCaptureSupport.attach(LifecycleAnchor)

        when:
        repository.createTask(sampleContext(), baseCommit(), PIN, StartStates.at('implement'))
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY)), TrackerWrite.OWED))

        then:
        def anchors = capture.list.findAll {
            it.formattedMessage.startsWith('task lifecycle commit written')
        }
        anchors.size() == 2
        anchors.every {
            it.level == Level.INFO && it.formattedMessage.contains('PROJ-1')
        }
        anchors[0].formattedMessage.endsWith("event=started")
        anchors[1].formattedMessage.endsWith("event=completed")

        cleanup:
        capture.detach()
    }

    def "FR3: the bare-object STARTED commit carries the initial state.json beside task.json"() {
        when:
        repository.createTask(sampleContext(), baseCommit(), PIN, StartStates.at('implement'))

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
        given: 'a task branch parked by an escalation over a state with an attempt burned'
        def burned = StartStates.at('implement').recordQualityFailure(AttemptRecords.of(
                        0, AttemptRecord.Result.QUALITY_FAILURE, Instant.EPOCH, [],
                        ExecutorUsage.none(), [], Stop.none()), ExecutorVersions.none())
        repository.createTask(sampleContext(), baseCommit(), PIN, burned)
        repository.apply('PROJ-1', new RunCommand.End(new RecordedOutcome.Escalated(new EscalationReport.AttemptsExhausted(1)), TrackerWrite.OWED))
        def before = gitOutput(bareDir, 'rev-list', '--count', refFor('PROJ-1')) as Integer

        when: 'the human answer is appended with the reset it implies'
        repository.apply('PROJ-1', Replies.returned(new Decision('proceed', 'implement', 'operator', Instant.EPOCH, DecisionScope.TASK), RuleFreeLaw.DEFINITION))

        then: 'exactly one commit was added — the two tree edits are one transition'
        (gitOutput(bareDir, 'rev-list', '--count', refFor('PROJ-1')) as Integer) == before + 1

        and: 'that one commit carries the decision and the reset counter together'
        TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1')))).context().decisions().size() == 1
        def state = StateJsonMapper.fromDto(StateJsonMapper.readDto(UntrustedText.branchDocument(
                        gitOutput(bareDir, 'show', "${refFor('PROJ-1')}:.gnomish-task/state.json"))))
        state.attemptsUsed() == 0
        (state.position() as Position.AtStage).name() == 'implement'
    }

    // FR10, NFR-R2 of fix-egress-denial-channel: the read position is no longer durable state, so a
    //     bare-object lifecycle rewrite over a tip whose documents still carry one writes neither
    //     document with it — and a cannotExecute park still records the denials it drained
    // Scenario: git/git-task-persistence / No written document carries a read position
    def "FR10: a bare-object #transition over a tip whose documents carry a read position writes none"() {
        given: 'a parked task whose task.json and state.json both carry the old read position'
        repository.createTask(sampleContext(), baseCommit(), PIN, StartStates.at('implement'))
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(StartStates.at('implement'), FinalContextFixture.ANY,
                new EscalationReport.AttemptsExhausted(1))), TrackerWrite.OWED))
        plantReadPositions('PROJ-1')
        assert readTaskJson('PROJ-1').contains('egressCursor') && readStateJson('PROJ-1').contains('egressCursor')

        when:
        write(repository)

        then: 'no document the transition wrote carries the field; a state.json it did not write is left as the tip had it'
        !readTaskJson('PROJ-1').contains('egressCursor')
        readStateJson('PROJ-1').contains('egressCursor') == !writesState

        and: 'a park of a round that could not execute still records its denials'
        transition != 'cannotExecute park' ||
                TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1'))).lastEscalation().denials().size() == 1

        where:
        transition | writesState | write
        'decision append' | true | { GitObjectsTaskRepository r ->
            r.apply('PROJ-1', Replies.returned(new Decision('proceed', 'implement', 'operator', Instant.EPOCH, DecisionScope.TASK), RuleFreeLaw.DEFINITION))
        }
        'resumed commit' | true | { GitObjectsTaskRepository r ->
            r.apply('PROJ-1', new RunCommand.ReturnWithoutReply())
        }
        'cannotExecute park' | false | { GitObjectsTaskRepository r ->
            r.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(StartStates.at('implement'), FinalContextFixture.ANY,
            new EscalationReport.CannotExecute(UntrustedText.subprocess('round timed out'), [
                Denial.unidentified(
                        new Finding('egress denied: paste.example.com:443', 'paste.example.com:443/upload', null))
            ]))), TrackerWrite.OWED))
        }
        'pending-marker clear' | false | { GitObjectsTaskRepository r ->
            r.confirmTerminalWrite('PROJ-1')
        }
    }

    private String readStateJson(String taskId) {
        gitOutput(bareDir, 'show', "${refFor(taskId)}:.gnomish-task/state.json")
    }

    /**
     * Writes the read position an earlier contract committed into both envelopes at the tip, the way a
     * sandboxed round's state commit and a cannotExecute park once did, landed with the register.
     */
    private void plantReadPositions(String taskId) {
        Path work = tempDir.resolve('cursor-work-' + taskId.toLowerCase())
        seedClone(tempDir, bareDir.toString(), work)
        gitOutput(work, 'checkout', '-B', 'gnomish/' + taskId, 'origin/gnomish/' + taskId)
        def mapper = TaskStateJson.mapper()
        ['task.json', 'state.json'].each { name ->
            Path file = work.resolve('.gnomish-task').resolve(name)
            def tree = mapper.readTree(Files.readString(file))
            tree.putObject('egressCursor').put('source', 'sha256:guard').put('position', '2026-09-05T10:00:00Z')
            Files.writeString(file, mapper.writeValueAsString(tree))
        }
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
                ClaimEpochSource.NONE)

        when:
        repository.createTask(sampleContext(), baseCommit(), PIN, StartStates.at('implement'))
        repo2.createTask(sampleContext(), TaskStart.commit(bare2, 'refs/heads/base'), PIN,
                StartStates.at('implement'))

        then: 'both branch tips are byte-identical commit objects'
        gitOutput(bareDir, 'rev-parse', refFor('PROJ-1')) == gitOutput(bare2, 'rev-parse', refFor('PROJ-1'))
    }

    // Scenario: git/git-task-persistence / Reading a gnome branch runs nothing
    // Scenario: git/git-task-persistence / Sandboxed lifecycle commits run on bare objects
    def "FR25: createTask never fires a factory-clone hook (bare-object commits bypass hooks)"() {
        given: 'a pre-commit hook that would fail any hook-running commit'
        StandIn.link(Files.createDirectories(bareDir.resolve('hooks')).resolve('pre-commit'), 'hook-refuse')

        when:
        repository.createTask(sampleContext(), baseCommit(), PIN, StartStates.at('implement'))

        then: 'the commit lands anyway — commit-tree/update-ref run no hooks'
        runner.run(bareDir, 'rev-parse', '--verify', refFor('PROJ-1')).exitCode() == 0
    }

    def "FR25: createTask throws when the branch already exists for the taskId"() {
        given:
        repository.createTask(sampleContext(), baseCommit(), PIN, StartStates.at('implement'))

        when:
        repository.createTask(sampleContext(), baseCommit(), PIN, StartStates.at('implement'))

        then:
        thrown(GitTaskRepositoryException)
    }

    // FR15: the start point is a commit the caller already peeled, so the only failure left here is
    // "this clone does not hold that object" — never "that name did not resolve".
    def "FR15: createTask throws when the start-point commit is not in this clone"() {
        when:
        repository.createTask(sampleContext(), TaskStart.ANY, PIN, StartStates.at('implement'))

        then:
        thrown(GitTaskRepositoryException)
    }

    def "FR25/D9: a return with a reply appends to decisions[], resets outcome to null, commits RESUMED"() {
        given: 'a task parked with a non-null outcome'
        repository.createTask(sampleContext(), baseCommit(), PIN, StartStates.at('implement'))
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(StartStates.at('implement'), FinalContextFixture.ANY,
                new EscalationReport.AttemptsExhausted(1))), TrackerWrite.OWED))
        def decision = new Decision('proceed to verify', 'implement', 'operator', null, DecisionScope.TASK)

        when:
        repository.apply('PROJ-1', Replies.returned(decision, RuleFreeLaw.DEFINITION))

        then:
        gitOutput(bareDir, 'log', '-1', '--format=%s', refFor('PROJ-1')) ==
                ServiceCommitMessages.subject(TaskLifecycleEvent.RESUMED)

        and:
        def content = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1'))))
        content.context().decisions() == [decision]
        content.outcome() == null
    }

    def "FR25: a return with a reply throws when no branch exists for the taskId"() {
        when:
        repository.apply('PROJ-1', Replies.returned(new Decision('go', 'implement', 'op', null, DecisionScope.TASK), RuleFreeLaw.DEFINITION))

        then:
        thrown(GitTaskRepositoryException)
    }

    def "FR25: recordOutcome commits the matching message and content for each outcome variant"() {
        given:
        repository.createTask(sampleContext(), baseCommit(), PIN, StartStates.at('implement'))

        when:
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(outcome), TrackerWrite.OWED))

        then: 'the outcome-recording commit is the tip and carries the expected message'
        gitOutput(bareDir, 'log', '-1', "--format=%s", refFor('PROJ-1'))
                == ServiceCommitMessages.subject(expectedEvent)

        and: 'task.json at the tip shows the recorded outcome type — Completed included, since its cleanup is a separate step (FR10 of harden-task-branch-contract)'
        def content = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1'))))
        expectedKind.isInstance(content.outcome())

        where:
        outcome | expectedEvent | expectedKind
        new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY) | TaskLifecycleEvent.COMPLETED | RecordedOutcome.Completed
        new TaskOutcome.Paused(StartStates.at('implement'), FinalContextFixture.ANY, 'implement') | TaskLifecycleEvent.PAUSED | RecordedOutcome.Paused
        new TaskOutcome.Escalated(StartStates.at('implement'), FinalContextFixture.ANY,
                new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), ConsultOptions.ofGnome([
                    UntrustedText.agent('yes'),
                    UntrustedText.agent('no')
                ]))) | TaskLifecycleEvent.ESCALATED | RecordedOutcome.Escalated
        new TaskOutcome.Aborted(StartStates.at('implement'), FinalContextFixture.ANY,
                new AttemptKey('PROJ-1', 'implement', 0), UntrustedText.subprocess('boom')) | TaskLifecycleEvent.ABORTED | RecordedOutcome.Aborted
    }

    // Scenario: git/git-task-persistence / Park outcome and marker are one commit
    def "FR25: recordOutcome for Escalated populates lastEscalation and the tracker-write pending marker"() {
        given:
        repository.createTask(sampleContext(), baseCommit(), PIN, StartStates.at('implement'))
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), ConsultOptions.ofGnome([
            UntrustedText.agent('yes'),
            UntrustedText.agent('no')
        ]))

        when:
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(StartStates.at('implement'), FinalContextFixture.ANY, report)), TrackerWrite.OWED))

        then:
        def content = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1'))))
        content.lastEscalation() == report
        content.trackerWritePending()
    }

    // Scenario: git/git-task-persistence / Abort outcome needs no environment
    def "FR25: recordOutcome for Aborted leaves the tracker-write pending marker unset, needs no environment"() {
        given:
        repository.createTask(sampleContext(), baseCommit(), PIN, StartStates.at('implement'))

        when: 'aborting records on the last harvested tip, factory-side, with no environment'
        repository.apply(
                'PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Aborted(StartStates.at('implement'), FinalContextFixture.ANY,
                new AttemptKey('PROJ-1', 'implement', 0), UntrustedText.subprocess('boom'))), TrackerWrite.OWED))

        then:
        def content = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1'))))
        !content.trackerWritePending()
        content.outcome() instanceof RecordedOutcome.Aborted
    }

    // FR10 of make-run-headless (design D8): the bare-object twin of the host rule — a park owing
    // no tracker write records its outcome with the marker key absent from the tip, in one commit.
    def "FR10 of make-run-headless: a park owing no tracker write (#event) records no pending marker over bare objects"() {
        given:
        repository.createTask(sampleContext(), baseCommit(), PIN, StartStates.at('implement'))

        when:
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(outcome), TrackerWrite.NONE))

        then: 'the tip carries the park and no marker key'
        def dto = TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1')))
        dto.outcome() != null
        dto.trackerWritePending() == null

        and: 'the outcome commit is the only commit the park added'
        gitOutput(bareDir, 'log', '-1', '--format=%s', refFor('PROJ-1')) == ServiceCommitMessages.subject(event)

        where:
        event | outcome
        TaskLifecycleEvent.ESCALATED | new TaskOutcome.Escalated(StartStates.at('implement'), FinalContextFixture.ANY, new EscalationReport.AttemptsExhausted(3))
        TaskLifecycleEvent.PAUSED | new TaskOutcome.Paused(StartStates.at('implement'), FinalContextFixture.ANY, 'implement')
    }

    // FR10 of harden-task-branch-contract: the cleanup commit is the destructive last step of the
    // completion sequence, so recordOutcome leaves the envelope in place for the tracker write to
    // follow — the container twin of the host repository's ordering.
    def "FR10: recordOutcome(Completed) leaves the envelope at the tip for finishCleanup to remove"() {
        given:
        repository.createTask(sampleContext(), baseCommit(), PIN, StartStates.at('implement'))

        when:
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY)), TrackerWrite.OWED))

        then:
        gitOutput(bareDir, 'ls-tree', refFor('PROJ-1'), '--', '.gnomish-task') != ''
        gitOutput(bareDir, 'log', '-1', '--format=%s', refFor('PROJ-1'))
                == ServiceCommitMessages.subject(TaskLifecycleEvent.COMPLETED)
    }

    // FR10 of harden-task-branch-contract: the park's receipt, container-side.
    def "FR10: confirmTerminalWrite clears the pending marker a park recorded"() {
        given:
        repository.createTask(sampleContext(), baseCommit(), PIN, StartStates.at('implement'))
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), ConsultOptions.ofGnome([
            UntrustedText.agent('yes'),
            UntrustedText.agent('no')
        ]))
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(StartStates.at('implement'), FinalContextFixture.ANY, report)), TrackerWrite.OWED))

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
        repository.createTask(sampleContext(), baseCommit(), PIN, StartStates.at('implement'))
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY)), TrackerWrite.OWED))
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
        repository.createTask(sampleContext(), baseCommit(), PIN, StartStates.at('implement'))
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY)), TrackerWrite.OWED))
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
        repository.createTask(sampleContext(), baseCommit(), PIN, StartStates.at('implement'))
        repository.apply('PROJ-1', new RunCommand.ArbiterDecided(new Decision('proceed', 'implement', 'operator', null, DecisionScope.TASK), RuleFreeLaw.DEFINITION))
        def commitsBefore = commitCount()

        when:
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY)), TrackerWrite.OWED))
        repository.finishCleanup('PROJ-1')

        then: 'the tip carries no .gnomish-task/ in its tree'
        gitOutput(bareDir, 'ls-tree', refFor('PROJ-1'), '--', '.gnomish-task') == ''

        and: 'the tip is the cleanup commit and its parent is the COMPLETED outcome commit'
        gitOutput(bareDir, 'log', '-1', '--format=%s', refFor('PROJ-1')) == ServiceCommitMessages.subject(TaskLifecycleEvent.CLEANUP)
        gitOutput(bareDir, 'log', '-1', '--format=%s', "${refFor('PROJ-1')}~1") ==
                ServiceCommitMessages.subject(TaskLifecycleEvent.COMPLETED)

        and: 'the completed task.json is still readable from the parent commit — history preserved'
        def historical = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(UntrustedText.branchDocument(readTaskJson('PROJ-1', '~1'))))
        historical.outcome() instanceof RecordedOutcome.Completed

        and: 'exactly two commits were appended (outcome + cleanup)'
        commitCount() == commitsBefore + 2
    }

    def "FR25/M4: non-Completed outcomes never add a cleanup commit, .gnomish-task/ stays at the tip"() {
        given:
        repository.createTask(sampleContext(), baseCommit(), PIN, StartStates.at('implement'))

        when:
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(outcome), TrackerWrite.OWED))

        then:
        gitOutput(bareDir, 'ls-tree', refFor('PROJ-1'), '--', '.gnomish-task') != ''
        allCommitMessages().every {
            it != ServiceCommitMessages.subject(TaskLifecycleEvent.CLEANUP)
        }

        where:
        outcome << [
            new TaskOutcome.Paused(StartStates.at('implement'), FinalContextFixture.ANY, 'implement'),
            new TaskOutcome.Escalated(StartStates.at('implement'), FinalContextFixture.ANY,
            new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), ConsultOptions.ofGnome([
                UntrustedText.agent('yes'),
                UntrustedText.agent('no')
            ]))),
            new TaskOutcome.Aborted(StartStates.at('implement'), FinalContextFixture.ANY,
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
        repository.createTask(sampleContext(), baseCommit(), PIN, StartStates.at('implement'))
        def started = gitOutput(bareDir, 'rev-parse', refFor('PROJ-1'))
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Paused(StartStates.at('implement'), FinalContextFixture.ANY, 'implement')), TrackerWrite.OWED))

        then:
        started != gitOutput(bareDir, 'rev-parse', refFor('PROJ-1'))
        gitOutput(bareDir, 'rev-parse', 'refs/gnomish-factory/PROJ-1') == gitOutput(bareDir, 'rev-parse', refFor('PROJ-1'))
    }

    // Scenario: git/git-task-persistence / A violation's Aborted outcome is built from the registered envelope
    def "FR18: an outcome other than Aborted over a range that fails the judgement lands nothing"() {
        given: 'a registered STARTED, and a commit above it carrying a forged envelope — moved by no factory writer'
        repository.createTask(sampleContext(), baseCommit(), PIN, StartStates.at('implement'))
        def forged = forgeAboveRegister()

        when:
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Paused(StartStates.at('implement'), FinalContextFixture.ANY, 'implement')), TrackerWrite.OWED))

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
        repository.createTask(sampleContext(), baseCommit(), PIN, StartStates.at('implement'))
        def registered = gitOutput(bareDir, 'rev-parse', 'refs/gnomish-factory/PROJ-1')
        def registeredState = gitOutput(bareDir, 'show', registered + ':.gnomish-task/state.json')
        def forged = forgeAboveRegister()

        when:
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Aborted(StartStates.at('implement'), FinalContextFixture.ANY, new AttemptKey('PROJ-1', 'implement', 0), UntrustedText.factory('range refused'))), TrackerWrite.OWED))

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
        repository.createTask(sampleContext(), baseCommit(), PIN, StartStates.at('implement'))
        gitOutput(bareDir, 'update-ref', '-d', 'refs/gnomish-factory/PROJ-1')

        when:
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Paused(StartStates.at('implement'), FinalContextFixture.ANY, 'implement')), TrackerWrite.OWED))

        then:
        def failure = thrown(GitTaskRepositoryException)
        failure.message.contains('refs/gnomish-factory/PROJ-1')
    }

    private List<String> allCommitMessages() {
        gitOutput(bareDir, 'log', '--format=%s', refFor('PROJ-1')).readLines()
    }
}
