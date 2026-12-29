package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.git.state.*
import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleEvent
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.*
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.Provenance
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir
/**
 * FR1 of add-git-workflow: {@code TaskRepository}'s git realization — create branch + first
 * task.json commit, append decision (resetting outcome), record outcome/escalation, per the
 * ServiceCommitMessages scheme (D14).
 */
class GitTaskRepositorySpec extends Specification implements BareGitRepoFixture {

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

    private static TaskContext sampleContext(String taskId = 'PROJ-1', List<Decision> decisions = []) {
        new TaskContext(taskId, UntrustedText.tracker('Fix the thing'), UntrustedText.tracker('Body text'), decisions)
    }

    private Path worktreeFor(String taskId) {
        registeredClone.worktrees().resolve(taskId)
    }

    private UntrustedText readTaskJson(String taskId, String ref = 'HEAD') {
        runner.run(worktreeFor(taskId), 'show', "${ref}:.gnomish-task/task.json").stdout()
    }

    // Scenario: git/git-task-persistence / Start creates the branch with the task context
    def "FR1: createTask creates the branch and commits task.json with the STARTED message"() {
        given:
        def context = sampleContext()

        when:
        repository.createTask(context, TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))

        then: 'the branch exists in the clone'
        runner.run(cloneDir, 'rev-parse', '--verify', 'gnomish/PROJ-1').exitCode() == 0

        and: 'the worktree carries a commit with the STARTED message'
        def worktree = worktreeFor('PROJ-1')
        def message = runner.run(worktree, 'log', '-1', '--format=%s').stdout().forParsing().trim()
        message == ServiceCommitMessages.subject(TaskLifecycleEvent.STARTED)

        and: 'task.json round-trips the context with null outcome/lastEscalation'
        def content = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(readTaskJson('PROJ-1')))
        content.context() == context
        content.outcome() == null
        content.lastEscalation() == null
        content.baseCommit() != null
    }

    // FR2 of harden-logging-observability: the host medium's lifecycle-commit anchor. One INFO
    // line per transition, at the one choke point every transition passes through — so a task's
    // branch-side story is reconstructible from the log without reading the branch.
    def "FR2: each lifecycle transition logs exactly one INFO anchor naming the event"() {
        given:
        def capture = LogCaptureSupport.attach(LifecycleAnchor)

        when: 'a task is created and then carried through a second transition'
        repository.createTask(sampleContext(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY)), TrackerWrite.OWED))

        then: 'one anchor per transition, in order, each naming its event and its task'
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

    // FR3 of harden-task-branch-contract: the STARTED commit carries the initial state.json
    // beside task.json. One commit, not two — a run that dies before its first round completes
    // still leaves a branch the next resume can read, which is the crash loop FR3 closes.
    // Scenario: git/git-task-persistence / A first-round crash resumes from the initial state
    // Scenario: git/git-task-persistence / Start creates the branch with the task context
    def "FR3: the STARTED commit carries the initial state.json beside task.json"() {
        when:
        repository.createTask(sampleContext(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))

        then: 'the STARTED commit itself — not a later one — holds state.json'
        def worktree = worktreeFor('PROJ-1')
        def files = runner.run(worktree, 'show', '--name-only', '--format=', 'HEAD').stdout()
        files.contains('.gnomish-task/task.json')
        files.contains('.gnomish-task/state.json')

        and: 'it records the pipeline\'s first stage with nothing burned yet'
        def state = StateJsonMapper.fromDto(StateJsonMapper.readDto(
                        runner.run(worktree, 'show', 'HEAD:.gnomish-task/state.json').stdout()))
        (state.position() as Position.AtStage).name() == 'implement'
        state.attemptsUsed() == 0
        state.attempts().isEmpty()
    }

    // FR1 of model-task-run-aggregate (design D1, D3): the STARTED commit's state.json opens the
    // task's first visit, by the start
    // Scenario: git/git-task-persistence / The start commit opens visit one
    def "FR1: the STARTED commit's state.json carries visit 1 opened by the start"() {
        when:
        repository.createTask(sampleContext(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))

        then:
        def written = StateJsonMapper.readDto(runner.run(worktreeFor('PROJ-1'), 'show', 'HEAD:.gnomish-task/state.json').stdout())
        written.visit() == new StateVisitDto(1, 'started', null, null, null)
        StateJsonMapper.fromDto(written).visit() == new StageVisit(1, VisitOpening.STARTED)
    }

    // FR4 of harden-task-branch-contract: the decision and the attempt-counter reset it implies
    // are one transition, so they are ONE commit — no tip ever reads "answered, but still
    // exhausted", which a resume would turn straight back into an escalation.
    // Scenario: git/git-task-persistence / Decision and attempt reset are one commit
    def "FR4: the decision commit carries the attempt-counter reset"() {
        given: 'a task whose stage burned an attempt before parking, recorded on the branch'
        repository.createTask(sampleContext(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        def worktree = worktreeFor('PROJ-1')
        def burned = StartStates.at('implement').recordQualityFailure(AttemptRecords.of(
                        0, AttemptRecord.Result.QUALITY_FAILURE, Instant.EPOCH, [],
                        ExecutorUsage.none(), [], Stop.none()), ExecutorVersions.none())
        HostRoundPersistence.over(runner, worktree, 'PROJ-1', ClaimEpochSource.NONE).persist('PROJ-1', burned,
                new ToolTrace(new AttemptKey('PROJ-1', 'implement', 0), []))
        repository.apply('PROJ-1', new RunCommand.End(new RecordedOutcome.Escalated(new EscalationReport.AttemptsExhausted(1)), TrackerWrite.OWED))
        def before = runner.run(worktree, 'rev-list', '--count', 'HEAD').stdout().forParsing().trim() as Integer

        when: 'the human answer is appended with the reset it implies'
        repository.apply('PROJ-1', Replies.returned(new Decision('proceed', 'implement', 'operator', Instant.EPOCH, DecisionScope.TASK), RuleFreeLaw.DEFINITION))

        then: 'exactly one commit was added'
        def after = runner.run(worktree, 'rev-list', '--count', 'HEAD').stdout().forParsing().trim() as Integer
        after == before + 1

        and: 'that one commit carries the decision and the reset counter together'
        TaskJsonMapper.fromDto(TaskJsonMapper.readDto(readTaskJson('PROJ-1'))).context().decisions().size() == 1
        def state = StateJsonMapper.fromDto(StateJsonMapper.readDto(
                        runner.run(worktree, 'show', 'HEAD:.gnomish-task/state.json').stdout()))
        state.attemptsUsed() == 0
        (state.position() as Position.AtStage).name() == 'implement'

        and: 'the tip it replaced still showed the burn — so the reset really landed with the decision'
        def parent = StateJsonMapper.fromDto(StateJsonMapper.readDto(
                        runner.run(worktree, 'show', 'HEAD~1:.gnomish-task/state.json').stdout()))
        parent.attemptsUsed() == 1
    }

    def "FR2/D7: createTask with an explicit baseRef records that commit as baseCommit"() {
        given: 'a second commit on the clone after the base we want to pin'
        def firstHead = runner.run(cloneDir, 'rev-parse', 'HEAD').stdout().forParsing().trim()
        new File(cloneDir.toFile(), 'b.txt').text = 'second'
        runner.run(cloneDir, 'add', 'b.txt')
        runner.run(cloneDir, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit', '-m', 'second')

        when:
        repository.createTask(sampleContext(), TaskStart.commit(cloneDir, firstHead), TaskStart.pin(firstHead, BaseRule.EXPLICIT_ARGUMENT), StartStates.at('implement'))

        then:
        def content = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(readTaskJson('PROJ-1')))
        content.baseCommit() == firstHead
    }

    // FR7 of add-base-ref-resolution: createTask pins the REAL rule that produced the ref, not a
    // stand-in — the ref and the rule land in the STARTED commit's task.json.
    // Scenario: git/git-task-persistence / Creation commit carries the pin
    def "FR7: createTask pins the resolved ref and its rule in the STARTED commit"() {
        when:
        repository.createTask(sampleContext(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.DESIGNATOR), StartStates.at('implement'))

        then:
        def content = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(readTaskJson('PROJ-1')))
        content.pin().ref() == 'HEAD'
        content.pin().rule() == BaseRule.DESIGNATOR
    }

    // FR7: the pin is not re-derived on later lifecycle commits — a decision and an outcome record
    // carry the SAME (ref, rule) forward unchanged, exactly like baseCommit already does.
    def "FR7: the pin survives a decision and an outcome record unchanged"() {
        given:
        repository.createTask(sampleContext(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.DESIGNATOR), StartStates.at('implement'))

        when:
        repository.apply('PROJ-1', new RunCommand.ArbiterDecided(new Decision('proceed', 'implement', 'operator', null, DecisionScope.TASK), RuleFreeLaw.DEFINITION))

        then:
        def afterDecision = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(readTaskJson('PROJ-1')))
        afterDecision.pin().ref() == 'HEAD'
        afterDecision.pin().rule() == BaseRule.DESIGNATOR

        when:
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY)), TrackerWrite.OWED))

        then:
        def afterOutcome = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(readTaskJson('PROJ-1', 'HEAD')))
        afterOutcome.pin().ref() == 'HEAD'
        afterOutcome.pin().rule() == BaseRule.DESIGNATOR
    }

    def "FR1: createTask throws when the branch already exists for the taskId"() {
        given:
        repository.createTask(sampleContext(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))

        when:
        repository.createTask(sampleContext(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))

        then:
        thrown(GitTaskRepositoryException)
    }

    def "FR5/D9: a return with a reply appends to decisions[], resets outcome to null, commits with RESUMED"() {
        given: 'a task parked with a non-null outcome'
        repository.createTask(sampleContext(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(StartStates.at('implement'), FinalContextFixture.ANY,
                new EscalationReport.AttemptsExhausted(1))), TrackerWrite.OWED))
        def decision = new Decision('proceed to verify', 'implement', 'operator', null, DecisionScope.TASK)

        when:
        repository.apply('PROJ-1', Replies.returned(decision, RuleFreeLaw.DEFINITION))

        then:
        def worktree = worktreeFor('PROJ-1')
        def message = runner.run(worktree, 'log', '-1', '--format=%s').stdout().forParsing().trim()
        message == ServiceCommitMessages.subject(TaskLifecycleEvent.RESUMED)

        and:
        def content = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(readTaskJson('PROJ-1')))
        content.context().decisions() == [decision]
        content.outcome() == null
    }

    def "FR1: recordOutcome commits the matching message and content for each outcome variant"() {
        given:
        repository.createTask(sampleContext(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))

        when:
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(outcome), TrackerWrite.OWED))

        then: 'the outcome-recording commit is the tip and carries the expected message'
        def worktree = worktreeFor('PROJ-1')
        commitMessageAt(worktree, 0) == ServiceCommitMessages.subject(expectedEvent)

        and: 'task.json at the tip shows the recorded outcome — including for Completed, whose cleanup is a separate step (FR10 of harden-task-branch-contract)'
        def content = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(readTaskJson('PROJ-1', 'HEAD')))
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

    private String commitMessageAt(Path worktree, int commitsBack) {
        runner.run(worktree, 'log', "-1", "--skip=${commitsBack}", '--format=%s').stdout().forParsing().trim()
    }

    // FR1, NFR-R2 of type-untrusted-text (design D1, revised 2026-09-17): the flow assertion the
    //     carrier's equality exists for — on the real medium, through the real adapter. The writer
    //     holds a subprocess carrier, the branch holds its bytes, and the reader mints a
    //     branch-document carrier; the two are one value, or every set and map key that spans the
    //     two media stops deduplicating without anything going red.
    def "FR1: an abort cause written to the branch equals the cause read back off it"() {
        given: 'a cause captured from a subprocess, with bytes a sink would have to neutralize'
        repository.createTask(sampleContext(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        def written = UntrustedText.subprocess('fatal: \u001B[2K refused\nCaused by: boom')

        when:
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Aborted(
                        StartStates.at('implement'), FinalContextFixture.ANY, new AttemptKey('PROJ-1', 'implement', 0), written)), TrackerWrite.OWED))

        then: 'what comes back off the branch is the same value, under the branch\'s provenance'
        def content = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(readTaskJson('PROJ-1')))
        def readBack = (content.outcome() as RecordedOutcome.Aborted).cause()
        readBack == written
        readBack.hashCode() == written.hashCode()
        readBack.provenance() == Provenance.BRANCH_DOCUMENT

        and: 'the medium carried the bytes, not a rendering of them'
        readBack.forParsing() == written.forParsing()
    }

    // Scenario: git/git-task-persistence / Parking records the outcome
    def "FR1: recordOutcome for Escalated populates lastEscalation"() {
        given:
        repository.createTask(sampleContext(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), ConsultOptions.ofGnome([
            UntrustedText.agent('yes'),
            UntrustedText.agent('no')
        ]))

        when:
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(StartStates.at('implement'), FinalContextFixture.ANY, report)), TrackerWrite.OWED))

        then:
        def content = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(readTaskJson('PROJ-1')))
        content.lastEscalation() == report
    }

    // Scenario: git/git-task-persistence / Parked and interrupted are distinguishable
    def "FR5: parked and interrupted tasks are distinguishable by outcome, side by side"() {
        given: 'two tasks escalated with a question, both resumed by a decision'
        repository.createTask(sampleContext('PROJ-PARKED'), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        repository.createTask(sampleContext('PROJ-INTERRUPTED'), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), ConsultOptions.ofGnome([
            UntrustedText.agent('yes'),
            UntrustedText.agent('no')
        ]))
        repository.apply('PROJ-PARKED', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(StartStates.at('implement'), FinalContextFixture.ANY, report)), TrackerWrite.OWED))
        repository.apply(
                'PROJ-INTERRUPTED', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(StartStates.at('implement'), FinalContextFixture.ANY, report)), TrackerWrite.OWED))
        def decision = new Decision('proceed to verify', 'implement', 'operator', null, DecisionScope.TASK)

        when: 'the interrupted task is resumed and its process dies mid-stage — no recordOutcome follows'
        repository.apply('PROJ-INTERRUPTED', Replies.returned(decision, RuleFreeLaw.DEFINITION))

        and: 'the parked task is, separately, genuinely parked again (recordOutcome IS called)'
        repository.apply('PROJ-PARKED', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Paused(StartStates.at('verify'), FinalContextFixture.ANY, 'verify')), TrackerWrite.OWED))

        then: 'the interrupted task.json shows outcome null — process death is indistinguishable from "still working" by design'
        def interrupted = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(readTaskJson('PROJ-INTERRUPTED')))
        interrupted.outcome() == null

        and: 'the parked task.json shows its recorded outcome'
        def parked = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(readTaskJson('PROJ-PARKED')))
        parked.outcome() instanceof RecordedOutcome.Paused

        and: 'both preserve lastEscalation from the earlier escalation — kept separately from outcome (FR5)'
        interrupted.lastEscalation() == report
        parked.lastEscalation() == report
    }

    // FR10 of harden-task-branch-contract: the cleanup commit is the destructive last step of the
    // completion sequence, so recordOutcome leaves the envelope in place for the tracker write to
    // follow — the CompletedUncleaned shape a kill in that window freezes.
    def "FR10: recordOutcome(Completed) leaves the envelope at the tip for finishCleanup to remove"() {
        given:
        repository.createTask(sampleContext(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))

        when:
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY)), TrackerWrite.OWED))

        then: 'the tip still carries the envelope, recording Completed'
        def worktree = worktreeFor('PROJ-1')
        runner.run(worktree, 'ls-tree', 'HEAD', '--', '.gnomish-task').stdout().forParsing().trim() != ''
        commitMessageAt(worktree, 0) == ServiceCommitMessages.subject(TaskLifecycleEvent.COMPLETED)
    }

    def "FR15/M4: recordOutcome for non-Completed outcomes never adds a cleanup commit, .gnomish-task/ stays"() {
        given:
        repository.createTask(sampleContext(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        def worktree = worktreeFor('PROJ-1')

        when:
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(outcome), TrackerWrite.OWED))

        then: '.gnomish-task/ is still present on disk and at HEAD'
        new File(worktree.toFile(), '.gnomish-task').exists()
        runner.run(worktree, 'ls-tree', 'HEAD', '--', '.gnomish-task').stdout().forParsing().trim() != ''

        and: 'no commit carries the cleanup message'
        allCommitMessages(worktree).every {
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

    // FR10, D10 of add-claim-heartbeat: recording a terminal PARK sets the durable "tracker-write
    // pending" marker before its (git-unfenced) tracker write, so a resuming instance can tell an
    // orphaned park from a settled one.
    def "FR10: recordOutcome for a park (#event) owing a tracker write sets the pending marker, round-tripping the branch"() {
        given:
        repository.createTask(sampleContext(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))

        when:
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(outcome), TrackerWrite.OWED))

        then: 'a fresh read of the branch tip sees the pending marker'
        def content = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(readTaskJson('PROJ-1')))
        content.trackerWritePending()

        where:
        event | outcome
        'ESCALATED' | new TaskOutcome.Escalated(StartStates.at('implement'), FinalContextFixture.ANY,
                new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), ConsultOptions.ofGnome([
                    UntrustedText.agent('yes'),
                    UntrustedText.agent('no')
                ])))
        'PAUSED' | new TaskOutcome.Paused(StartStates.at('implement'), FinalContextFixture.ANY, 'implement')
    }

    // FR10, D10: a non-park terminal outcome never sets the marker (Aborted's write is best-effort;
    // Completed's reconcile is decided by cleanup-detection, not the marker).
    def "FR10: recordOutcome for Aborted leaves the tracker-write pending marker unset"() {
        given:
        repository.createTask(sampleContext(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))

        when:
        repository.apply(
                'PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Aborted(StartStates.at('implement'), FinalContextFixture.ANY, new AttemptKey('PROJ-1', 'implement', 0),
                UntrustedText.subprocess('boom'))), TrackerWrite.OWED))

        then:
        !TaskJsonMapper.fromDto(TaskJsonMapper.readDto(readTaskJson('PROJ-1'))).trackerWritePending()
    }

    // FR10 of make-run-headless (design D8): a park that owes no tracker write — a manual run's —
    // records its outcome with NO marker at all: the key is absent from the tip's task.json, not
    // set and then cleared, so no receipt commit is ever owed.
    def "FR10 of make-run-headless: a park owing no tracker write (#event) records no pending marker on the tip"() {
        given:
        repository.createTask(sampleContext(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))

        when:
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(outcome), TrackerWrite.NONE))

        then: 'the tip carries the park and no marker key'
        def dto = TaskJsonMapper.readDto(readTaskJson('PROJ-1'))
        dto.outcome() != null
        dto.trackerWritePending() == null

        and: 'the outcome commit is the only commit the park added'
        gitOutput(cloneDir, 'log', '-1', '--format=%s', 'gnomish/PROJ-1')
                == ServiceCommitMessages.subject(TaskLifecycleEvent.valueOf(event))

        where:
        event | outcome
        'ESCALATED' | new TaskOutcome.Escalated(StartStates.at('implement'), FinalContextFixture.ANY, new EscalationReport.AttemptsExhausted(3))
        'PAUSED' | new TaskOutcome.Paused(StartStates.at('implement'), FinalContextFixture.ANY, 'implement')
    }

    // FR10, D10: once the park's tracker write confirms, confirmTerminalWrite clears the marker in a
    // new commit, preserving the recorded outcome and escalation.
    def "FR10: confirmTerminalWrite clears the pending marker while preserving the recorded park outcome"() {
        given:
        repository.createTask(sampleContext(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), ConsultOptions.ofGnome([
            UntrustedText.agent('yes'),
            UntrustedText.agent('no')
        ]))
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(StartStates.at('implement'), FinalContextFixture.ANY, report)), TrackerWrite.OWED))

        when:
        repository.confirmTerminalWrite('PROJ-1')

        then: 'the marker is cleared'
        def content = TaskJsonMapper.fromDto(TaskJsonMapper.readDto(readTaskJson('PROJ-1')))
        !content.trackerWritePending()

        and: 'the recorded outcome and escalation survive the clear'
        content.outcome() != null
        content.lastEscalation() == report

        and: 'the clear is a dedicated write-confirmed commit at the tip'
        def worktree = worktreeFor('PROJ-1')
        runner.run(worktree, 'log', '-1', '--format=%s').stdout().forParsing().trim() ==
                ServiceCommitMessages.subject(TaskLifecycleEvent.WRITE_CONFIRMED)
    }

    // FR10 of fix-egress-denial-channel: a branch whose earlier rounds ran in a box may still carry
    //     the read position an earlier contract committed; no host-side rewrite writes it again
    // Scenario: git/git-task-persistence / No written document carries a read position
    def "FR10: host lifecycle rewrites over a tip whose documents carry a read position write none"() {
        given: 'a task branch whose envelopes carry the read position a container-mode run committed'
        repository.createTask(sampleContext(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        stampReadPositions('PROJ-1')
        assert tipDocument('PROJ-1', 'task.json').contains('egressCursor')
        assert tipDocument('PROJ-1', 'state.json').contains('egressCursor')

        when: 'a park, its receipt and the resume that answers it each rewrite the envelopes'
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(StartStates.at('implement'), FinalContextFixture.ANY,
                new EscalationReport.AttemptsExhausted(1))), TrackerWrite.OWED))
        def afterPark = tipDocument('PROJ-1', 'task.json')
        repository.confirmTerminalWrite('PROJ-1')
        def afterReceipt = tipDocument('PROJ-1', 'task.json')
        repository.apply('PROJ-1', Replies.returned(new Decision('proceed', 'implement', 'operator', null, DecisionScope.TASK), RuleFreeLaw.DEFINITION))

        then: 'no document any of them committed carries the field'
        !afterPark.contains('egressCursor')
        !afterReceipt.contains('egressCursor')
        !tipDocument('PROJ-1', 'task.json').contains('egressCursor')
        !tipDocument('PROJ-1', 'state.json').contains('egressCursor')
    }

    // FR2 of fix-envelope-medium: the three read-modify-write sites take their input from the
    //     branch tip, so a worktree file a killed predecessor left dirty — a staged half-write, an
    //     edit whose commit never came — can never be carried forward into a lifecycle commit. Each
    //     scenario below drives one site over a worktree whose file disagrees with the tip.
    def "FR2: the decision rewrite carries the tip's DTO forward, never the worktree's"() {
        given: 'a task branch'
        repository.createTask(sampleContext(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        def recorded = TaskJsonMapper.readDto(readTaskJson('PROJ-1'))

        and: 'an uncommitted worktree edit of a field the rewrite carries'
        smudge('PROJ-1', 'task.json') {
            it.put('createdAt', '2001-01-01T00:00:00Z')
        }

        when:
        repository.apply('PROJ-1', new RunCommand.ArbiterDecided(new Decision('proceed', 'implement', 'operator', null, DecisionScope.TASK), RuleFreeLaw.DEFINITION))

        then: 'the decision commit carries what the branch recorded; the disk edit decided nothing'
        TaskJsonMapper.readDto(readTaskJson('PROJ-1')).createdAt() == recorded.createdAt()
    }

    def "FR2: the terminal-write receipt clears the tip's DTO, never the worktree's"() {
        given: 'a park whose tip carries the pending marker'
        repository.createTask(sampleContext(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Paused(StartStates.at('implement'), FinalContextFixture.ANY, 'implement')), TrackerWrite.OWED))
        def recorded = TaskJsonMapper.readDto(readTaskJson('PROJ-1'))

        and: 'an uncommitted worktree edit of a field the receipt carries'
        smudge('PROJ-1', 'task.json') {
            it.put('createdAt', '2001-01-01T00:00:00Z')
        }

        when:
        repository.confirmTerminalWrite('PROJ-1')

        then: 'the receipt commit preserves every field of the tip, and clears only the marker'
        def committed = TaskJsonMapper.readDto(readTaskJson('PROJ-1'))
        committed == recorded.withTrackerWritePending(null)
        !TaskJsonMapper.fromDto(committed).trackerWritePending()
    }

    // FR10 of fix-egress-denial-channel: the rewrite renders state.json from the state it is given,
    //     so neither the worktree's file nor the tip's contributes a field to the commit
    // Scenario: git/git-task-persistence / A half-written worktree file is never carried forward
    def "FR2: a lifecycle rewrite takes no field from a worktree state.json that differs from the tip's"() {
        given: 'a branch whose tip state.json carries a read position'
        repository.createTask(sampleContext(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        stampReadPositions('PROJ-1')

        and: 'an uncommitted worktree edit of state.json: another position, another counter, another read position'
        smudge('PROJ-1', 'state.json') {
            it.put('attemptsUsed', 7)
            it.putObject('position').put('type', 'atStage').put('stage', 'from-disk')
            it.putObject('egressCursor').put('source', 'sha256:from-disk').put('position', '2026-09-21T00:00:00Z')
        }
        def reset = StartStates.at('implement').decided()

        when: 'a lifecycle rewrite regenerates state.json'
        repository.apply('PROJ-1', new RunCommand.ArbiterDecided(new Decision('proceed', 'implement', 'operator', null, DecisionScope.TASK), RuleFreeLaw.DEFINITION))

        then: 'the committed file is exactly what the tip plus the rewrite imply: the reset state, rendered alone'
        def committed = tipDocument('PROJ-1', 'state.json')
        TaskStateJson.mapper().readTree(committed) == TaskStateJson.mapper().readTree(
                TaskStateJson.mapper().writeValueAsString(StateJsonMapper.toDto(reset)))
        StateJsonMapper.fromDto(StateJsonMapper.readDto(UntrustedText.branchDocument(committed))) == reset
    }

    // FR2 of fix-envelope-medium: every transition that rewrites the envelope runs on a branch that
    //     carries one, so a tip without it is a fault — reported exactly as the worktree read's I/O
    //     failure was, never absorbed into a rewrite over a fabricated DTO. A cleaned tip is the one
    //     state that reaches these calls with no envelope, and it is reachable only by a caller
    //     driving a lifecycle write after the completion cleanup.
    def "FR2: #transition fails loudly when the tip carries no task envelope"() {
        given: 'a branch whose cleanup commit took the envelope off the tip'
        repository.createTask(sampleContext(), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        repository.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY)), TrackerWrite.OWED))
        repository.finishCleanup('PROJ-1')
        assert runner.run(worktreeFor('PROJ-1'), 'ls-tree', 'HEAD', '--', '.gnomish-task').stdout().forParsing().trim() == ''

        when:
        rewrite.call(repository)

        then:
        def e = thrown(GitTaskRepositoryException)
        e.message.contains('task.json')

        where:
        transition | rewrite
        'the decision rewrite' | { GitTaskRepository it ->
            it.apply('PROJ-1', Replies.returned(new Decision('proceed', 'implement', 'operator', null, DecisionScope.TASK), RuleFreeLaw.DEFINITION))
        }
        'the outcome rewrite' | { GitTaskRepository it ->
            it.apply('PROJ-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Paused(StartStates.at('implement'), FinalContextFixture.ANY, 'implement')), TrackerWrite.OWED))
        }
        'the write receipt' | { GitTaskRepository it ->
            it.confirmTerminalWrite('PROJ-1')
        }
    }

    /** The committed content of one envelope file at the worktree's {@code HEAD}. */
    private String tipDocument(String taskId, String file) {
        runner.run(worktreeFor(taskId), 'show', 'HEAD:.gnomish-task/' + file).stdout().forParsing()
    }

    /** Edits the worktree's copy of one envelope file through {@code edit}, leaving it uncommitted. */
    private void smudge(String taskId, String file, Closure edit) {
        Path path = worktreeFor(taskId).resolve('.gnomish-task').resolve(file)
        def tree = TaskStateJson.mapper().readTree(Files.readString(path))
        edit(tree)
        Files.writeString(path, TaskStateJson.mapper().writeValueAsString(tree))
    }

    /**
     * Writes the read position an earlier contract committed into both envelopes, as a container-mode
     * run would have left them, and commits both with the register.
     */
    private void stampReadPositions(String taskId) {
        Path worktree = worktreeFor(taskId)
        ['state.json', 'task.json'].each { file ->
            smudge(taskId, file) {
                it.putObject('egressCursor').put('source', 'sha256:guard').put('position', '2026-09-05T10:00:00Z')
            }
        }
        runner.run(worktree, 'add', '-A')
        runner.run(worktree, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit', '-m', 'round state')
        // A container round's state commit, registered as its closing transaction would (design D13).
        assert runner.run(worktree, 'update-ref', 'refs/gnomish-factory/' + taskId, 'HEAD').exitCode() == 0
    }

    private int commitCount(Path worktree) {
        runner.run(worktree, 'rev-list', '--count', 'HEAD').stdout().forParsing().trim() as int
    }

    private List<String> allCommitMessages(Path worktree) {
        runner.run(worktree, 'log', '--format=%s').stdout().forParsing().readLines()
    }
}
