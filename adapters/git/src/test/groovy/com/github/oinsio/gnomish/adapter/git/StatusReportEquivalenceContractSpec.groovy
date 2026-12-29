package com.github.oinsio.gnomish.adapter.git

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.git.BranchStateResult
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.CheckResult
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedConsult
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolCall
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.status.LawReadings
import com.github.oinsio.gnomish.status.Outcome
import com.github.oinsio.gnomish.status.RecordedTaskReport
import com.github.oinsio.gnomish.status.StatusReport
import com.github.oinsio.gnomish.status.StatusReportReferenceFixture
import com.github.oinsio.gnomish.status.json.StatusReportJsonMapper
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR4, M2 of add-git-workflow: the equivalence contract test. A {@link StatusReport} built in
 * memory from a task's context, state and recorded escalation/outcome must render byte-identically
 * to the {@link StatusReport} built from what {@link BranchStateReader} reads of the same task's
 * persisted {@code .gnomish-task/} state files — every field is state-derived, so there is nothing to except
 * (FR6 of make-run-headless withdrew the live-only {@code activity} and {@code attemptLimit}). Both
 * renderings are anchored against the same
 * task/attempt data that backs {@code status-report-v1.reference.json} ({@link
 * StatusReportReferenceFixture}, the one owner of that sample since FR2 of
 * fix-denial-attribution-durability — this spec rebuilt it by hand until then), so it stays the ground truth
 * for the JSON contract shape on both sides (design D5): state-file DTOs are a separate
 * contract, kept aligned with the status-report view by this content-equivalence test rather
 * than by DTO reuse.
 */
class StatusReportEquivalenceContractSpec extends Specification implements BareGitRepoFixture, RegisteredBranchFixture {

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    def mapper = new StatusReportJsonMapper()

    Path cloneDir
    RegisteredClone registeredClone

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'clone')
        new File(cloneDir.toFile(), 'a.txt').text = 'first'
        runner.run(cloneDir, 'add', 'a.txt')
        runner.run(cloneDir, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit', '-m', 'init')
        registeredClone = RegisteredCloneFixture.registered(tempDir.resolve('home'), cloneDir)
    }

    // Scenario: git/git-task-persistence / Equivalence with the live report
    // Scenario: observability/status-report / Future consumers verify against the same reference files
    // Scenario: observability/status-report / A consult's denial is shown with its decision request
    // Scenario: observability/status-report / Interrupted-round denials are shown for the task
    def "FR4: StatusReport rendered from state files is identical to the in-memory report, anchored by status-report-v1.reference.json"() {
        given: 'the same task/attempt data that backs the reference fixture, built in memory'
        def taskId = StatusReportReferenceFixture.TASK_ID
        def context = StatusReportReferenceFixture.referenceContext()
        def state = StatusReportReferenceFixture.referenceTaskState()

        def escalation = StatusReportReferenceFixture.referenceEscalation()
        def memoryReport = StatusReportReferenceFixture.referenceReport()

        and: 'the equivalent task.json + state.json content, committed to the task branch exactly as the git adapters would'
        def taskRepository = new GitTaskRepository(runner, registeredClone, ClaimEpochSource.NONE, new VirtualClock())
        taskRepository.createTask(new TaskContext(taskId, context.title(), context.body(), []), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def worktree = registeredClone.worktrees().resolve(taskId)

        and: 'the task escalated (recording lastEscalation durably, FR5) and was then resumed with the decision — outcome resets to null while lastEscalation is retained, exactly like the reference fixture (outcome: null, lastEscalation populated)'
        taskRepository.apply(taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(state, FinalContextFixture.ANY, escalation)), TrackerWrite.OWED))
        // FR4 of harden-task-branch-contract: the decision's own commit carries the attempt-counter
        // reset, so the round the answered stage then runs is what puts the reference state back on
        // the branch — the same order a real resume writes these commits in.
        taskRepository.apply(taskId, Replies.returned(context.decisions().first(), RuleFreeLaw.DEFINITION))
        def trace = new ToolTrace(new AttemptKey(taskId, 'implement', 1), [
            new ToolCall(0, 'Edit', Instant.parse('2026-07-16T14:35:10Z'), Duration.ofMillis(2100))
        ])
        HostRoundPersistence.over(runner, worktree, taskId, ClaimEpochSource.NONE).persist(taskId, RoundStates.withRound(state, trace.key()), trace)

        when: 'both are rendered through the same JSON mapper'
        def memoryJson = mapper.serialize(memoryReport)

        registerTip(cloneDir, taskId)
        // FR19, UX6 of fix-egress-denial-channel: the reference's interrupted-round denials land by
        // the denials commit, the one writer of the list (the bare-object writer, design D16).
        assert objectsRepository().append(taskId, StatusReportReferenceFixture.referenceInterruptedRoundDenials())

        def result = new BranchStateReader(runner, VirtualTimeGitRetries.gitInfrastructure()).read(cloneDir, taskId)
        def stateFileReport = reportOf(result)
        def stateFileJson = mapper.serialize(stateFileReport)

        then: 'the in-memory rendering matches the shared reference fixture (the ground truth anchor)'
        memoryJson == referenceJsonText()

        and: 'the state-file rendering is byte-identical to the in-memory one read against the same law, the decision round\'s consult denial and the task\'s interrupted-round denial included (FR22, FR19 of fix-egress-denial-channel)'
        stateFileJson == mapper.serialize(StatusReportReferenceFixture.referenceReport(LawReadings.NOT_READ))
        stateFileJson.contains('"consultDenials"')
        stateFileJson.contains('"interruptedRoundDenials"')
        !stateFileJson.contains('guard-start-2')
        !stateFileJson.contains('guard-start-3')
    }

    // FR4, M1 of fix-denial-report-attachment: the equivalence must hold with denials present too
    //     — a denial the round recorded has to survive the commit and read back the same on both
    //     sides, or a resuming instance would see a different history than the run did
    def "FR4: a passing attempt's denial survives the state file and renders identically on both sides"() {
        given: 'a passing round that recorded one egress denial'
        def taskId = 'manual-20260716-143502-d1'
        def denial = Denial.unidentified(new Finding(
                        'egress denied: paste.example.com:443', 'paste.example.com:443/upload', 'kind=http method=POST'))
        def check = new CheckResult(
                new CheckRef(0, UntrustedText.manifest('builtin:files_exist')), new Verdict.Pass(null, []), Duration.ofMillis(3), Severity.BLOCKING, [])
        def attempt = AttemptRecords.of(
                0, AttemptRecord.Result.PASSED, Instant.parse('2026-07-16T14:35:10Z'),
                [check], ExecutorUsage.none(), [denial], Stop.none())
        def state = new TaskState(new Position.AtStage('implement'), StageVisit.first(), 1, [attempt], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
        def context = new TaskContext(taskId, UntrustedText.tracker('Fix flaky OrderServiceSpec'), UntrustedText.tracker('body'), [])
        def memoryReport = StatusReport.build(context, state, LawReadings.NOT_READ, null, null, [])

        and: 'the round committed to the task branch exactly as the git adapters would'
        def taskRepository = new GitTaskRepository(runner, registeredClone, ClaimEpochSource.NONE, new VirtualClock())
        taskRepository.createTask(context, TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def worktree = registeredClone.worktrees().resolve(taskId)
        HostRoundPersistence.over(runner, worktree, taskId, ClaimEpochSource.NONE)
                .persist(taskId, RoundStates.withRound(state, new AttemptKey(taskId, 'implement', 0)),
                new ToolTrace(new AttemptKey(taskId, 'implement', 0), []))

        when: 'the branch is read back and both renderings go through the same mapper'
        registerTip(cloneDir, taskId)
        def result = new BranchStateReader(runner, VirtualTimeGitRetries.gitInfrastructure()).read(cloneDir, taskId)
        def stateFileReport = reportOf(result)

        then: 'the denial came back with the attempt, and the attempt is still passed (FR2)'
        stateFileReport.attempts()[0].denials() == [denial]
        stateFileReport.attempts()[0].result() == AttemptRecord.Result.PASSED

        and: 'the two renderings are byte-identical, denials included'
        mapper.serialize(stateFileReport) == mapper.serialize(memoryReport)
    }

    // FR22, UX7 of fix-egress-denial-channel (design D20): the canonical document pins a decision
    //     request whose consult was refused a request (the reference's second round, carried
    //     through state.json above); this one pins the other side of the contract — a consult
    //     refused nothing comes back from the branch with no consultDenials field at all
    // Scenario: observability/status-report / A consult refused nothing shows no section
    def "FR22: a decision request whose consult refused nothing reads back from state.json with no consultDenials field"() {
        given: 'a decision round whose consult could not decide and was refused nothing'
        def taskId = 'manual-20260716-143502-q1'
        def consult = new RecordedConsult('claude@built-in', DecisionScope.TASK, Instant.parse('2026-07-16T14:41:02Z'),
                new RecordedConsult.CannotDecide(UntrustedText.agent('no recorded decision covers it')), [])
        def attempt = AttemptRecords.of(
                0, AttemptRecord.Result.DECISION_NEEDED, Instant.parse('2026-07-16T14:40:00Z'),
                [], ExecutorUsage.none(), [], new Stop.DecisionNeeded(UntrustedText.agent('Pin or vendor?'), ConsultOptions.ofGnome([
                    UntrustedText.agent('pin'),
                    UntrustedText.agent('vendor')
                ]), consult))
        def state = new TaskState(new Position.AtStage('implement'), StageVisit.first(), 0, [attempt], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
        def context = new TaskContext(taskId, UntrustedText.tracker('Fix flaky OrderServiceSpec'), UntrustedText.tracker('body'), [])
        def memoryReport = StatusReport.build(context, state, LawReadings.NOT_READ, null, null, [])

        and: 'the round committed to the task branch exactly as the git adapters would'
        def taskRepository = new GitTaskRepository(runner, registeredClone, ClaimEpochSource.NONE, new VirtualClock())
        taskRepository.createTask(context, TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def worktree = registeredClone.worktrees().resolve(taskId)
        HostRoundPersistence.over(runner, worktree, taskId, ClaimEpochSource.NONE)
                .persist(taskId, RoundStates.withRound(state, new AttemptKey(taskId, 'implement', 0)),
                new ToolTrace(new AttemptKey(taskId, 'implement', 0), []))

        when: 'the branch is read back and both renderings go through the same mapper'
        registerTip(cloneDir, taskId)
        def result = new BranchStateReader(runner, VirtualTimeGitRetries.gitInfrastructure()).read(cloneDir, taskId)
        def stateFileReport = reportOf(result)
        def stateFileJson = mapper.serialize(stateFileReport)

        then: 'the consult came back with the request, and the request carries no consultDenials field'
        (stateFileReport.attempts()[0].stop() as Stop.DecisionNeeded).consult() == consult
        def stop = new ObjectMapper().readValue(stateFileJson, Map).currentStage.attempts.first().stop
        stop.type == 'decisionNeeded'
        !stop.containsKey('consultDenials')

        and: 'the two renderings are byte-identical'
        stateFileJson == mapper.serialize(memoryReport)
    }

    // FR2, M1 of fix-denial-attribution-durability: the round that could not execute left no
    //     attempt record, so its denials ride the escalation. The equivalence has to hold for
    //     them too — a resuming instance reading task.json must see the same blocked egress the
    //     run reported, and the attempt history must stay untouched by their presence.
    // Scenario: observability/status-report / State and live renders agree
    def "FR2: a cannotExecute escalation's denials survive task.json and render identically on both sides"() {
        given: 'a task parked after a round was killed on its round timeout, having tried a denied egress'
        def taskId = 'manual-20260716-143502-c1'
        def denial = Denial.unidentified(new Finding(
                        'egress denied: paste.example.com:443', 'paste.example.com:443/upload', 'kind=http method=POST'))
        def escalation = new EscalationReport.CannotExecute(UntrustedText.subprocess('round timed out after 15m'), [denial])
        def state = StartStates.at('implement')
        def context = new TaskContext(taskId, UntrustedText.tracker('Fix flaky OrderServiceSpec'), UntrustedText.tracker('body'), [])
        def memoryReport = StatusReport.build(context, state, LawReadings.NOT_READ, escalation, new Outcome.Escalated(escalation), [])

        and: 'the park committed to the task branch exactly as the git adapters would'
        def taskRepository = new GitTaskRepository(runner, registeredClone, ClaimEpochSource.NONE, new VirtualClock())
        taskRepository.createTask(context, TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), state)
        taskRepository.apply(taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(state, FinalContextFixture.ANY, escalation)), TrackerWrite.OWED))

        when: 'the branch is read back and both renderings go through the same mapper'
        registerTip(cloneDir, taskId)
        def result = new BranchStateReader(runner, VirtualTimeGitRetries.gitInfrastructure()).read(cloneDir, taskId)
        def stateFileReport = reportOf(result)

        then: 'the escalation came back carrying its denial'
        (stateFileReport.lastEscalation() as EscalationReport.CannotExecute).denials() == [denial]

        and: 'the round that could not execute burned no attempt and recorded none (FR1)'
        stateFileReport.attemptsUsed() == 0
        stateFileReport.attempts().isEmpty()

        and: 'the two renderings are byte-identical, escalation denials included'
        mapper.serialize(stateFileReport) == mapper.serialize(memoryReport)
    }

    // FR19, UX6 of fix-egress-denial-channel (design D16): the interrupted-round denials the
    //     denials commit appended to task.json reach the report through the reader's one parse of
    //     the registered envelope, and render identically to the report built in memory with them
    // Scenario: observability/status-report / Interrupted-round denials are shown for the task
    def "FR19: a task's interrupted-round denials survive task.json and render identically on both sides, without their identities"() {
        given: 'a parked task whose kept guard held a denial no record reports'
        def taskId = 'manual-20260716-143502-i1'
        def denial = new Denial(new Finding(
                        'egress denied: paste.example.com:443', 'paste.example.com:443/upload', 'kind=http method=POST'),
                new DenialIdentity('fedcba9876543210fedcba9876543210', '7'))
        def state = StartStates.at('implement')
        def escalation = new EscalationReport.AttemptsExhausted(1)
        def context = new TaskContext(taskId, UntrustedText.tracker('Fix flaky OrderServiceSpec'), UntrustedText.tracker('body'), [])
        def memoryReport = StatusReport.build(context, state, LawReadings.NOT_READ, escalation, new Outcome.Escalated(escalation), [denial])

        and: 'the park and the denials commit landed by the bare-object writer, as the container path writes them'
        def repository = objectsRepository()
        repository.createTask(context, TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), state)
        repository.apply(taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(state, FinalContextFixture.ANY, escalation)), TrackerWrite.OWED))
        assert repository.append(taskId, [denial])

        when: 'the branch is read back and both renderings go through the same mapper'
        def result = new BranchStateReader(runner, VirtualTimeGitRetries.gitInfrastructure()).read(cloneDir, taskId)
        def stateFileReport = reportOf(result)

        then: 'the report carries the denial as the record holds it'
        stateFileReport.interruptedRoundDenials() == [denial]

        and: 'the two renderings are byte-identical, the section included and the identity left out'
        def stateFileJson = mapper.serialize(stateFileReport)
        stateFileJson == mapper.serialize(memoryReport)
        new ObjectMapper().readValue(stateFileJson, Map).interruptedRoundDenials*.location == [
            'paste.example.com:443/upload'
        ]
        !stateFileJson.contains('fedcba9876543210')
    }

    /** The report of what the branch reader read, against a law neither side of the comparison holds. */
    private static StatusReport reportOf(BranchStateResult result) {
        def found = result as BranchStateResult.Found
        RecordedTaskReport.of(found.record(), found.state(), LawReadings.NOT_READ)
    }

    /** The container's bare-object writer over this spec's clone: the one writer of the denials commit. */
    private GitObjectsTaskRepository objectsRepository() {
        new GitObjectsTaskRepository(
                GitObjects.open(cloneDir.resolve('.git'), Files.createDirectories(tempDir.resolve('index'))),
                runner, cloneDir, new VirtualClock(), ClaimEpochSource.NONE)
    }

    private static String referenceJsonText() {
        StatusReportEquivalenceContractSpec.getResourceAsStream('/status-report-v1.reference.json').getText('UTF-8')
    }
}
