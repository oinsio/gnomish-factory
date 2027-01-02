package com.github.oinsio.gnomish.app

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.adapter.git.LifecycleAnchorIdentitySpec
import com.github.oinsio.gnomish.adapter.git.LifecycleEventWrites
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.HumanReply
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.TrackerTask
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.VisitOpening
import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.time.Instant

/**
 * FR12, FR13 of add-tracker-port (task 5.7): {@link TakeDecisionResume#resume} — collects
 * decisions at resume claim (FR12), acks the freshest pending reply before acting
 * (ack-before-acting, FR12), and re-parks a {@code DecisionNeeded} with no pending reply,
 * restating the question (FR13, design D12). {@code AttemptsExhausted} resumes on the return
 * alone when no reply is pending (design D12), its reset landing first through the resumed write
 * (FR7 of make-checkpoint-gate-durable).
 */
class TakeDecisionResumeSpec extends TakeResumeSpecBase {

    private static HumanReply reply(String body, String isoInstant) {
        new HumanReply(body, Instant.parse(isoInstant))
    }

    // FR13, D12: a DecisionNeeded park with no pending reply re-parks, restating the question, and
    // no engine run happens.
    // Scenario: tracker/tracker-take / Returned without an answer
    def "DecisionNeeded with empty replies re-parks restating the question, no engine run"() {
        given:
        def taskId = 'PROJ-1'
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, resumableBaseRef()), TaskStart.pin(resumableBaseRef(), BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def afterRound = StartStates.at('build')
        persistOneRound(taskId, afterRound)
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), ConsultOptions.ofGnome([
            UntrustedText.agent('yes'),
            UntrustedText.agent('no')
        ]))
        def escalatedState = new TaskState(afterRound.position(), afterRound.visit(), 1, afterRound.attempts(), afterRound.totals(), ExecutorVersions.none(), [], 0)
        repository().apply(taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(escalatedState, FinalContextFixture.ANY, report)), TrackerWrite.OWED))

        def runner = newTakeResumeRunner()
        def bootstrap = runner.bootstrap(cloneDir, taskId)
        tracker.collectDecisions(REF) >> []

        when:
        def result = newDecisionResume(runner, pipeline()).resume(
                resumeOrder(pipeline(), taskId), bootstrap, escalatedState)

        then: 'the question was restated in the park report'
        1 * tracker.park(REF, ParkReason.ESCALATION, {
            it.contains('continue?')
        })
        0 * tracker.acknowledgeDecision(*_)

        and:
        result instanceof TakeResult.AwaitingHuman
        (result as TakeResult.AwaitingHuman).reason() == ParkReason.ESCALATION
        (result as TakeResult.AwaitingHuman).report().contains('continue?')
    }

    // FR8, D9 as amended 2026-12-07 of add-decision-arbiter (task 6.3): the re-park is composed by
    // the same function as the fresh park — the question, the task's decisions read from the branch,
    // the return path — so restating the question never drops the list the human vetoes from.
    // Scenario: pipeline/decision-arbiter / An escalation park lists the task's decisions
    // Scenario: pipeline/decision-arbiter / A re-park keeps the return path
    def "the re-park restating the question lists the branch's decisions after it, then the return path"() {
        given:
        def taskId = 'PROJ-1'
        def at = Instant.parse('2026-12-07T10:00:00Z')
        def decided = new TaskContext(taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body'), [
            new Decision('use postgres', 'plan', 'operator', at, DecisionScope.TASK),
            new Decision('keep the schema', 'build', 'tracker', at, DecisionScope.TASK)
        ])
        repository().createTask(decided, TaskStart.commit(cloneDir, resumableBaseRef()), TaskStart.pin(resumableBaseRef(), BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def afterRound = StartStates.at('build')
        persistOneRound(taskId, afterRound)
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), ConsultOptions.ofGnome([
            UntrustedText.agent('yes'),
            UntrustedText.agent('no')
        ]))
        def escalatedState = new TaskState(afterRound.position(), afterRound.visit(), 1, afterRound.attempts(), afterRound.totals(), ExecutorVersions.none(), [], 0)
        repository().apply(taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(escalatedState, decided, report)), TrackerWrite.OWED))

        def runner = newTakeResumeRunner()
        def bootstrap = runner.bootstrap(cloneDir, taskId)
        tracker.collectDecisions(REF) >> []
        String posted = null

        when:
        newDecisionResume(runner, pipeline()).resume(resumeOrder(pipeline(), taskId), bootstrap, escalatedState)

        then:
        1 * tracker.park(REF, ParkReason.ESCALATION, _) >> { _, __, String text ->
            posted = text
        }

        and: 'both decisions, numbered and attributed, between the question and the return path'
        def lines = posted.readLines()
        def asked = lines.findIndexOf { it.contains('continue?') }
        def first = lines.indexOf('  - #1 (by operator) [stage: plan]')
        def second = lines.indexOf('  - #2 (by tracker) [stage: build]')
        asked >= 0 && first> asked && second> first
        posted.endsWith(EscalationParkComment.REPLY_REQUIRED_RETURN_PATH)
    }

    // FR12: a single pending reply on a DecisionNeeded park is acked BEFORE the engine resumes
    // (ack-before-acting), then the engine resumes with the decision appended.
    // Scenario: tracker/tracker-take / Ack precedes acting
    // Scenario: tracker/tracker-take / Reply consumed on resume
    // Scenario: tracker/tracker-take / The mandate resumes from the recorded outcome
    def "DecisionNeeded with one pending reply acks before acting, then resumes"() {
        given:
        def taskId = 'PROJ-2'
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, resumableBaseRef()), TaskStart.pin(resumableBaseRef(), BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def afterRound = StartStates.at('build')
        persistOneRound(taskId, afterRound)
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), ConsultOptions.ofGnome([
            UntrustedText.agent('yes'),
            UntrustedText.agent('no')
        ]))
        def escalatedState = new TaskState(afterRound.position(), afterRound.visit(), 1, afterRound.attempts(), afterRound.totals(), ExecutorVersions.none(), [], 0)
        repository().apply(taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(escalatedState, FinalContextFixture.ANY, report)), TrackerWrite.OWED))

        def runner = newTakeResumeRunner()
        def bootstrap = runner.bootstrap(cloneDir, taskId)
        tracker.collectDecisions(REF) >> [
            reply('go ahead', '2026-07-18T09:00:00Z')
        ]
        def callOrder = []
        tracker.acknowledgeDecision(REF, inert('go ahead')) >> {
            callOrder << 'ack'
        }
        // fetchTask is called by the engine's revocation/abort machinery once the run is under way,
        // so its first invocation after resume() starts is a reliable "engine has begun" marker.
        tracker.fetchTask(_) >> {
            callOrder << 'engine-started'
            new TrackerTask(
                    REF, new TaskSnapshot('PROJ-2', UntrustedText.tracker('title'), UntrustedText.tracker('body')),
                    new TrackerTaskState.Working(INSTANCE.value()),
                    AbortFacts.none(), false)
        }

        when:
        def result = newDecisionResume(runner, pipeline()).resume(
                resumeOrder(pipeline(), taskId), bootstrap, escalatedState)

        then: 'ack happens before the engine resumes (no fetchTask call preceded it)'
        callOrder.indexOf('ack') == 0

        and:
        result instanceof TakeResult.Delivered
    }

    // FR12: with multiple pending replies, the LAST (freshest) one in posting order is the one
    // acted on and acknowledged.
    def "DecisionNeeded with multiple pending replies acts on the freshest one"() {
        given:
        def taskId = 'PROJ-3'
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, resumableBaseRef()), TaskStart.pin(resumableBaseRef(), BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def afterRound = StartStates.at('build')
        persistOneRound(taskId, afterRound)
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), ConsultOptions.ofGnome([
            UntrustedText.agent('yes'),
            UntrustedText.agent('no')
        ]))
        def escalatedState = new TaskState(afterRound.position(), afterRound.visit(), 1, afterRound.attempts(), afterRound.totals(), ExecutorVersions.none(), [], 0)
        repository().apply(taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(escalatedState, FinalContextFixture.ANY, report)), TrackerWrite.OWED))

        def runner = newTakeResumeRunner()
        def bootstrap = runner.bootstrap(cloneDir, taskId)
        tracker.collectDecisions(REF) >> [
            reply('first reply', '2026-07-18T09:00:00Z'),
            reply('second reply', '2026-07-18T09:05:00Z'),
            reply('freshest reply', '2026-07-18T09:10:00Z')
        ]

        when:
        newDecisionResume(runner, pipeline()).resume(
                resumeOrder(pipeline(), taskId), bootstrap, escalatedState)

        then:
        1 * tracker.acknowledgeDecision(REF, inert('freshest reply'))
        0 * tracker.acknowledgeDecision(REF, inert('first reply'))
        0 * tracker.acknowledgeDecision(REF, inert('second reply'))
    }

    // D12: AttemptsExhausted with no pending reply still resumes the engine (the return itself is
    // confirmation) — no ack, no decision appended, attempt-counter reset applies.
    def "AttemptsExhausted with no pending reply resumes without ack, attempt counter reset applies"() {
        given: 'attempt limit 1, already exhausted before resume'
        def taskId = 'PROJ-4'
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, resumableBaseRef()), TaskStart.pin(resumableBaseRef(), BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def afterRound = StartStates.at('build')
        persistOneRound(taskId, afterRound)
        def exhaustedState = new TaskState(afterRound.position(), afterRound.visit(), 1, afterRound.attempts(), afterRound.totals(), ExecutorVersions.none(), [], 0)
        def report = new EscalationReport.AttemptsExhausted(1)
        repository().apply(taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(exhaustedState, FinalContextFixture.ANY, report)), TrackerWrite.OWED))

        def runner = newTakeResumeRunner()
        def bootstrap = runner.bootstrap(cloneDir, taskId)
        def limitOnePipeline = new PipelineDefinition(
                '1', new AutonomyLimits(1), [stage()])
        tracker.collectDecisions(REF) >> []

        when:
        def result = newDecisionResume(runner, limitOnePipeline).resume(
                resumeOrder(limitOnePipeline, taskId), bootstrap, exhaustedState)

        then:
        0 * tracker.acknowledgeDecision(*_)
        0 * tracker.park(*_)
        result instanceof TakeResult.Delivered

        and: 'FR7 of make-checkpoint-gate-durable: the reset landed as ONE resumed commit before the run'
        def subjects = gitOutput(cloneDir, 'log', '--reverse', '--format=%s', "gnomish/${taskId}").readLines()
        subjects.count('gnomish: task resumed') == 1
        subjects.indexOf('gnomish: task resumed') == subjects.indexOf('gnomish: task escalated') + 1
        // the next commit is the round's own: its snapshot (design D22 of migrate-verify-to-executor-contract)
        // or, for a round with none, its round commit
        subjects[subjects.indexOf('gnomish: task resumed') + 1] ==~ /gnomish: (snapshot|round) build#.*/
        def resumed = gitOutput(cloneDir, 'log', '--format=%H %s', "gnomish/${taskId}").readLines()
                .find { it.endsWith(' gnomish: task resumed') }.split(' ')[0]
        def json = new ObjectMapper()
        json.readTree(gitOutput(cloneDir, 'show', "${resumed}:.gnomish-task/task.json")).path('outcome').isNull()
        json.readTree(gitOutput(cloneDir, 'show', "${resumed}:.gnomish-task/state.json")).path('attemptsUsed').asInt() == 0
    }

    // D12: AttemptsExhausted with a pending reply still acks and appends it — meaningful context
    // even though not required for resume.
    // Scenario: tracker/tracker-take / Reply consumed on resume
    def "AttemptsExhausted with a pending reply acks and appends it, then resumes"() {
        given:
        def taskId = 'PROJ-5'
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, resumableBaseRef()), TaskStart.pin(resumableBaseRef(), BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def afterRound = StartStates.at('build')
        persistOneRound(taskId, afterRound)
        def exhaustedState = new TaskState(afterRound.position(), afterRound.visit(), 1, afterRound.attempts(), afterRound.totals(), ExecutorVersions.none(), [], 0)
        def report = new EscalationReport.AttemptsExhausted(1)
        repository().apply(taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(exhaustedState, FinalContextFixture.ANY, report)), TrackerWrite.OWED))

        def runner = newTakeResumeRunner()
        def bootstrap = runner.bootstrap(cloneDir, taskId)
        def limitOnePipeline = new PipelineDefinition(
                '1', new AutonomyLimits(1), [stage()])
        tracker.collectDecisions(REF) >> [
            reply('try again', '2026-07-18T09:00:00Z')
        ]

        when:
        def result = newDecisionResume(runner, limitOnePipeline).resume(
                resumeOrder(limitOnePipeline, taskId), bootstrap, exhaustedState)

        then:
        1 * tracker.acknowledgeDecision(REF, inert('try again'))
        result instanceof TakeResult.Delivered

        and: 'the reply text was appended durably via GitTaskRepository#apply'
        def historicalTaskJsons = gitOutput(cloneDir, 'log', "gnomish/${taskId}", '--format=%H')
                .lines()
                .findAll {
                    gitExitCode(cloneDir, 'show', "${it}:.gnomish-task/task.json") == 0
                }
                .collect {
                    gitOutput(cloneDir, 'show', "${it}:.gnomish-task/task.json")
                }
        historicalTaskJsons.any { it.contains('try again') }
    }

    // FR1, FR6 of model-task-run-aggregate (design D1, D6, row 9 of the state table): a human reply
    // goes through the decision transition, so the decision commit opens the next visit, decided,
    // on the stage the task was parked at
    // Scenario: git/git-task-persistence / A decision opens a visit on the same stage
    def "a reply to a park during visit 2 lands the decision commit at the same stage in visit 3, decided"() {
        given: 'a DecisionNeeded park at build, recorded during visit 2'
        def taskId = 'PROJ-7'
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, resumableBaseRef()), TaskStart.pin(resumableBaseRef(), BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def parked = parkedInVisit2(taskId)
        def report = new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), ConsultOptions.ofGnome([
            UntrustedText.agent('yes'),
            UntrustedText.agent('no')
        ]))
        repository().apply(taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(parked, FinalContextFixture.ANY, report)), TrackerWrite.OWED))
        def runner = newTakeResumeRunner()
        def bootstrap = runner.bootstrap(cloneDir, taskId)
        tracker.collectDecisions(REF) >> [
            reply('go ahead', '2026-07-18T09:00:00Z')
        ]

        when:
        def result = newDecisionResume(runner, pipeline()).resume(resumeOrder(pipeline(), taskId), bootstrap, parked)

        then:
        result instanceof TakeResult.Delivered

        and: 'the decision commit carries the decision, the same stage and visit 3, decided'
        def commit = resumedCommit(taskId)
        def json = new ObjectMapper()
        gitOutput(cloneDir, 'show', "${commit}:.gnomish-task/task.json").contains('go ahead')
        def state = json.readTree(gitOutput(cloneDir, 'show', "${commit}:.gnomish-task/state.json"))
        state.path('position').path('stage').asText() == 'build'
        state.path('visit').path('number').asInt() == 3
        state.path('visit').path('openedBy').asText() == 'decided'
    }

    // FR1, FR6 of model-task-run-aggregate (design D1, D6, row 10 of the state table): a bare return
    // of an escalation goes through the resume transition, so the resumed commit opens the next
    // visit, resumed
    // Scenario: git/git-task-persistence / A return with no reply opens a visit
    def "a bare return of an exhausted park during visit 2 lands the resumed commit in visit 3, resumed"() {
        given:
        def taskId = 'PROJ-8'
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, resumableBaseRef()), TaskStart.pin(resumableBaseRef(), BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def parked = parkedInVisit2(taskId)
        repository().apply(taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(parked, FinalContextFixture.ANY,
                new EscalationReport.AttemptsExhausted(1))), TrackerWrite.OWED))
        def runner = newTakeResumeRunner()
        def bootstrap = runner.bootstrap(cloneDir, taskId)
        tracker.collectDecisions(REF) >> []

        when:
        def result = newDecisionResume(runner, pipeline()).resume(resumeOrder(pipeline(), taskId), bootstrap, parked)

        then:
        result instanceof TakeResult.Delivered

        and: 'the resumed commit records the next visit number, opened by the resume'
        def state = new ObjectMapper().readTree(gitOutput(cloneDir, 'show', "${resumedCommit(taskId)}:.gnomish-task/state.json"))
        state.path('visit').path('number').asInt() == 3
        state.path('visit').path('openedBy').asText() == 'resumed'
        state.path('attemptsUsed').asInt() == 0
    }

    /**
     * One round of {@code build} burned and recorded during visit 2, opened by an advance, on the
     * branch itself: the state the park is recorded with is the state its tip records. The write of
     * a return reads that tip and decides on it (design D17 of model-task-run-aggregate), so a
     * state held in memory alone would not be the one the return continues from.
     */
    private TaskState parkedInVisit2(String taskId) {
        def visit2 = new TaskState(new Position.AtStage('build'), new StageVisit(2, VisitOpening.ADVANCED), 1, [],
        StartStates.at('build').totals(), ExecutorVersions.none(), [], 0)
        persistOneRound(taskId, visit2)
        RoundStates.withRound(visit2, new AttemptKey(taskId, 'build', 0))
    }

    /** The one outcome-clearing commit of the branch: the decision commit or the resumed commit. */
    private String resumedCommit(String taskId) {
        def commits = gitOutput(cloneDir, 'log', '--format=%H %s', "gnomish/${taskId}").readLines()
                .findAll { it.endsWith(' gnomish: task resumed') }
        assert commits.size() == 1
        commits[0].split(' ')[0]
    }

    // Task 9.2 of model-task-run-aggregate (design D8, D17), the premise of the move: the switch
    // over branch.lastEscalation() becomes the run's answer, which reads the report of the recorded
    // outcome. The two are one only if every lifecycle writer leaves outcome Escalated(report)
    // exactly with lastEscalation equal to that report, on every commit of the branch and on both
    // media: each event's own writer (the table of LifecycleAnchorIdentitySpec), and a history of
    // every escalation kind re-parked, returned and ended through both the old methods and apply.
    def "premise: on every commit the #medium medium's lifecycle writers leave, an Escalated outcome's report is lastEscalation"() {
        given:
        def checked = 0
        def escalatedSeen = 0
        def judge = { LifecycleEventWrites w ->
            def history = new BranchHistory(w.clone, LifecycleEventWrites.TASK)
            history.commits().each { commit ->
                if (gitExitCode(w.clone, 'cat-file', '-e', "${commit}:${BranchHistory.TASK_JSON}") != 0) {
                    return
                }
                def record = history.record(commit)
                checked++
                if (record.outcome() instanceof RecordedOutcome.Escalated) {
                    escalatedSeen++
                    assert record.lastEscalation() == (record.outcome() as RecordedOutcome.Escalated).report():
                    "${medium} ${history.subject(commit)}: outcome ${record.outcome()} but lastEscalation ${record.lastEscalation()}"
                }
            }
        }

        when: 'each event is written by its own writer, on a branch of its own'
        def n = 0
        LifecycleAnchorIdentitySpec.WRITES.each { event, row ->
            if (!(medium in row[0])) {
                return
            }
            def w = new LifecycleEventWrites(Files.createDirectories(tempDir.resolve("premise-${n++}")), medium)
            w."${row[1]}"()
            w."${row[2]}"()
            judge(w)
        }

        and: 'one branch is escalated with every kind in turn, returned, re-escalated and ended'
        def w = new LifecycleEventWrites(Files.createDirectories(tempDir.resolve('premise-history')), medium)
        def task = LifecycleEventWrites.TASK
        def start = LifecycleEventWrites.START
        def question = new EscalationReport.DecisionNeeded(UntrustedText.agent('which way?'), ConsultOptions.ofGnome([UntrustedText.agent('left')]))
        def verify = new EscalationReport.CannotVerify(
                new CheckRef(0, UntrustedText.manifest('tests')), UntrustedText.subprocess('boom'), UntrustedText.subprocess(''))
        def decision = new Decision('go left', 'implement', 'tracker', Instant.EPOCH, DecisionScope.TASK)
        w.create()
        w.escalate()
        w.confirmTerminalWrite()
        w.repository.apply(task, new RunCommand.ReturnWithoutReply())
        w.repository.apply(task, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(start, FinalContextFixture.ANY, question)), TrackerWrite.OWED))
        w.repository.apply(task, new RunCommand.ReturnWithoutReply())
        w.repository.apply(task, Replies.returned(decision, RuleFreeLaw.DEFINITION))
        w.repository.apply(task, new RunCommand.End(new RecordedOutcome.Escalated(verify), TrackerWrite.OWED))
        w.repository.apply(task, new RunCommand.End(
                        new RecordedOutcome.Escalated(new EscalationReport.BudgetExhausted(UntrustedText.factory('cost 10'))), TrackerWrite.OWED))
        w.repository.apply(task, new RunCommand.ReturnWithoutReply())
        w.abort()
        w.repository.apply(task, new RunCommand.ReturnWithoutReply())
        w.repository.apply(task, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(start, FinalContextFixture.ANY, question)), TrackerWrite.NONE))
        w.returnWithReply()
        w.escalate()
        if (medium != 'host') {
            w.appendDenials()
        }
        w.complete()
        judge(w)

        then: 'every commit carrying task.json was judged, and Escalated outcomes were among them'
        checked> 0
        escalatedSeen >= 8

        where:
        medium << ['host', 'container']
    }

    // Precondition guard: an INFRA-kind lastEscalation (CannotVerify) must never reach this
    // method — it is a caller error, not a case this class handles.
    def "an INFRA-kind lastEscalation throws IllegalStateException"() {
        given:
        def taskId = 'PROJ-6'
        repository().createTask(context(taskId), TaskStart.commit(cloneDir, resumableBaseRef()), TaskStart.pin(resumableBaseRef(), BaseRule.LOCAL_HEAD), StartStates.at('build'))
        def afterRound = StartStates.at('build')
        persistOneRound(taskId, afterRound)
        def escalatedState = new TaskState(afterRound.position(), afterRound.visit(), 1, afterRound.attempts(), afterRound.totals(), ExecutorVersions.none(), [], 0)
        def report = new EscalationReport.CannotVerify(
                new CheckRef(0, UntrustedText.manifest('tests')), UntrustedText.subprocess('boom'), UntrustedText.subprocess(''))
        repository().apply(taskId, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(escalatedState, FinalContextFixture.ANY, report)), TrackerWrite.OWED))

        def runner = newTakeResumeRunner()
        def bootstrap = runner.bootstrap(cloneDir, taskId)
        tracker.collectDecisions(REF) >> []

        when:
        newDecisionResume(runner, pipeline()).resume(
                resumeOrder(pipeline(), taskId), bootstrap, escalatedState)

        then:
        thrown(IllegalStateException)
    }

    /**
     * The comment plane's rendering of the acknowledged reply, as the tracker write publishes it:
     * the inline shape, no label and no fence (design D6 of type-untrusted-text, revised
     * 2026-09-19) — the reply is the human's own words quoted back, which is the one thing an
     * "untrusted machine output" label would be untrue about.
     */
    private static String inert(String text) {
        UntrustedText.tracker(text).forCommentInline()
    }
}
