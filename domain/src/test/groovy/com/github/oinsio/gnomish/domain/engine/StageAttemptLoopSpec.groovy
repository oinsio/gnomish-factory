package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.CheckRouting
import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedCheckRounds
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.Unpriced
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualSleeper
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.BuiltInExecutors
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.testfixtures.JudgeChecks
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import java.time.Instant
import spock.lang.Specification

/**
 * StageAttemptLoop, task 5.2 — one attempt round driven end to end through
 * Engine.run: execute the stage once, verify its checks, and record the round WITH
 * its executor/judge metrics, then classify the overall verdict (FR4, FR13). This
 * task wires only the CannotVerify terminal: a round whose verification cannot reach
 * a verdict is recorded but NOT counted (attemptsUsed unchanged) and escalates as
 * EscalationReport.CannotVerify naming the failing check. The Pass (advancement, task
 * 5.8) and Fail (quality-failure retry, task 5.3) arms are stubs not exercised here.
 * Implements FR4, FR13 of add-stage-engine.
 */
class StageAttemptLoopSpec extends Specification {

    static final def WORKSPACE = new FakeWorkspace()
    static final def CONTEXT = new TaskContext('TASK-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])

    def executor = new ScriptedExecutor()
    def builtinRunner = new ScriptedCheckRounds()
    def commandRunner = new ScriptedCheckRounds()
    def externalClient = new ScriptedCheckRounds()
    def persistence = new InMemoryAttemptPersistence()
    def listener = new RecordingEventListener()
    def clock = new VirtualClock()
    def sleeper = new VirtualSleeper(clock)

    EnginePorts ports() {
        new EnginePorts(CheckRouting.of(executor, builtinRunner, commandRunner, externalClient),
                listener, persistence, VirtualTimeEquipment.on(clock, sleeper), RoundIdentity.inPlace())
    }

    static VerifyCheck.Executor builtin(String name) {
        VerifyChecks.builtin(name, [:])
    }

    static VerifyCheck.Judge judge() {
        JudgeChecks.agent('criteria.md', 'model')
    }

    static StageDefinition stage(String name, int attemptLimit, List<VerifyCheck> verify) {
        new StageDefinition(name, 'purpose', [], [],
        new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', verify, new AutonomyLimits(attemptLimit), AdvancementMode.AUTO)
    }

    static PipelineDefinition pipeline(StageDefinition... stages) {
        new PipelineDefinition('1', new AutonomyLimits(3), stages.toList())
    }

    static ExecutionResult completed(ExecutorUsage usage) {
        ExecutionResult.completed(usage, new ToolTrace(new AttemptKey('TASK-1', 'build', 0), []), [])
    }

    // FR4, FR13: a check that CannotVerify escalates without burning an attempt, and the
    //     round is still recorded with its check results and usages (recorded, not counted)
    //     The scripted cannot-verify is answered by the check's round as `failed/infrastructure`
    //     (ScriptedCheckRounds through ScriptedAnswers), the verdict executor's own status.
    // Scenario: pipeline/stage-engine / Unburned round is still recorded
    // Scenario: pipeline/stage-engine / Check infrastructure failure burns no attempt
    // Scenario: verification/verification-hardening / Malformed judge verdict burns no attempt
    def "escalates CannotVerify recording the round without counting it"() {
        given: 'a stage whose single builtin check cannot be verified, run by a Completed executor'
        def stageDef = stage('build', 3, [builtin('files_exist')])
        builtinRunner.scripted << new Verdict.CannotVerify(UntrustedText.subprocess('binary not found'), UntrustedText.subprocess('no such tool'))
        executor.scripted << completed(ExecutorUsage.none())

        when: 'the run is driven'
        def outcome = new Engine().run(pipeline(stageDef), CONTEXT, StartStates.at('build'), WORKSPACE, ports())

        then: 'the outcome is Escalated(CannotVerify) naming the failing check with its reason and details'
        outcome instanceof TaskOutcome.Escalated
        def report = outcome.report() as EscalationReport.CannotVerify
        report.check() == CheckRef.of(0, stageDef.verify()[0])
        report.reason().forLog() == 'binary not found'
        report.details().forLog() == 'no such tool'

        and: 'the round was recorded but no attempt was burned'
        def finalState = outcome.finalState()
        finalState.attemptsUsed() == 0
        finalState.attempts().size() == 1

        and: 'FR12 of add-decision-arbiter: the engine issued the check request once, and no request again'
        builtinRunner.requests.size() == 1

        and: 'the recorded round is round 0 carrying the CannotVerify check result'
        def record = finalState.attempts()[0]
        record.round() == 0
        record.checkResults().size() == 1
        record.checkResults()[0].checkRef() == CheckRef.of(0, stageDef.verify()[0])
        record.checkResults()[0].verdict() instanceof Verdict.CannotVerify

        and: 'the engine classified the round explicitly as CANNOT_VERIFY (FR13, D5)'
        // FR13: a CannotVerify round records the CANNOT_VERIFY result classification.
        record.result() == AttemptRecord.Result.CANNOT_VERIFY

        and: 'FR5 of make-checkpoint-gate-durable: the round carries its stop, the escalation content'
        record.stop() == new Stop.CannotVerify(report.check(), report.reason(), report.details())
        record.stop() == new Stop.CannotVerify(CheckRef.of(0, stageDef.verify()[0]),
                UntrustedText.subprocess('binary not found'), UntrustedText.subprocess('no such tool'))
    }

    // FR13: the recorded round carries the executor's usage and each judge vote as participant
    //     entries — the metrics of the round land in attempts()[0] (FR15 of define-executor-contract)
    // Scenario: pipeline/stage-engine / Round metrics carry wall time, tool aggregates and per-model tokens
    def "records the executor and judge usage of the round"() {
        given: 'a stage with a judge check that cannot verify, and a Completed executor reporting usage'
        def stageDef = stage('build', 3, [judge()])
        def executorUsage = new ExecutorUsage(Duration.ofSeconds(4), [], Unpriced.of(['model-a': new TokenUsage(100, 40, 0, 0)]))
        executor.scripted << completed(executorUsage)
        def voteTokens = ['model-a': new TokenUsage(7, 3, 0, 0)]
        // The judge's check round (design D2 of extract-agent-round-runner) answers failed/infrastructure
        // with the usage it reported, as a malformed reply comes to.
        externalClient.scripted << new ExecutionResult(
                new ExecutionResult.Failed(ExecutionResult.FailureClass.INFRASTRUCTURE,
                UntrustedText.subprocess('model unparseable'), [], UntrustedText.subprocess('gibberish')),
                null, new ExecutorUsage(Duration.ZERO, [], Unpriced.of(voteTokens)),
                new ToolTrace(new AttemptKey('TASK-1', 'build', 0), []), [])

        when: 'the run is driven'
        def outcome = new Engine().run(pipeline(stageDef), CONTEXT, StartStates.at('build'), WORKSPACE, ports())

        then: 'the round records the executor as its transform entry, verbatim'
        def record = outcome.finalState().attempts()[0]
        record.usage()[0] == Participants.transform('claude', executorUsage)
        record.usage()[0].wallTime() == Duration.ofSeconds(4)
        record.usage()[0].byModel() == ['model-a': new ModelUsage(new TokenUsage(100, 40, 0, 0), null)]

        and: 'and the judge vote gathered during verification as its own verdict entry, vote 0'
        record.usage()[1] == Participants.verdict(BuiltInExecutors.CLAUDE, 0, Unpriced.of(voteTokens))
        record.usage()*.role() == [
            ExecutorRole.TRANSFORM,
            ExecutorRole.VERDICT
        ]
        record.usage()*.vote() == [null, 0]
    }

    // FR13: the executor is invoked exactly once with attempt 0 and the run's stage and context
    def "invokes the executor once with attempt zero and the run's stage and context"() {
        given: 'a stage whose check cannot verify so the run terminates after one round'
        def stageDef = stage('build', 3, [builtin('files_exist')])
        builtinRunner.scripted << new Verdict.CannotVerify(UntrustedText.subprocess('binary not found'), UntrustedText.subprocess(''))
        executor.scripted << completed(ExecutorUsage.none())

        when: 'the run is driven'
        new Engine().run(pipeline(stageDef), CONTEXT, StartStates.at('build'), WORKSPACE, ports())

        then: 'the executor was called exactly once'
        executor.requests.size() == 1

        and: 'the single request carries attempt 0 and the run\'s stage and context'
        def request = executor.requests[0]
        request.attempt() == 0
        request.stage().is(stageDef)
        request.context().is(CONTEXT)
    }

    // FR15: the recorded round carries startedAt equal to the Clock reading taken WHEN the round
    //     BEGAN — even when the clock advances DURING execution/verification, the timestamp is the
    //     begin instant, not a later reading. Asserted for every round result the engine records.
    // Scenario: pipeline/stage-engine / Round start is timestamped
    def "records startedAt as the begin-of-round Clock reading, unaffected by mid-round advance"() {
        given: "the clock is at a known begin instant and advances mid-round during verification"
        clock.advance(Duration.between(clock.instant(), begin))
        def stageDef = stage('build', 3, [builtin('files_exist')])
        builtinRunner.onRun = { check, workspace ->
            clock.advance(Duration.ofMinutes(5))
        }
        builtinRunner.scripted << verdict
        executor.scripted << completed(ExecutorUsage.none())

        when: 'the run is driven'
        new Engine().run(pipeline(stageDef), CONTEXT, StartStates.at('build'), WORKSPACE, ports())

        then: 'the round is recorded with startedAt = the begin reading, not the advanced clock'
        // read from persistence: a passing round advances and resets finalState().attempts(), but
        // the persisted entry captured the round's state at commit time, before any advancement.
        def record = persistence.entries[0].state.attempts()[0]
        record.result() == expectedResult
        record.startedAt() == begin
        clock.instant() == begin.plus(Duration.ofMinutes(5))

        and: 'FR5 of make-checkpoint-gate-durable: only the CannotVerify round carries a stop'
        (record.stop() instanceof Stop.CannotVerify) == (expectedResult == AttemptRecord.Result.CANNOT_VERIFY)
        (record.stop() == Stop.none()) == (expectedResult != AttemptRecord.Result.CANNOT_VERIFY)

        where:
        begin | verdict || expectedResult
        Instant.parse('2026-07-16T14:00:00Z') | new Verdict.Pass(null, []) || AttemptRecord.Result.PASSED
        Instant.parse('2026-07-16T14:00:00Z') | new Verdict.Fail([]) || AttemptRecord.Result.QUALITY_FAILURE
        Instant.parse('2026-07-16T14:00:00Z') | new Verdict.CannotVerify(UntrustedText.subprocess('x'), UntrustedText.subprocess('y')) || AttemptRecord.Result.CANNOT_VERIFY
    }

    // FR15: a DecisionNeeded round — no verify chain runs — still carries startedAt equal to the
    //     Clock reading taken when the round began.
    // Scenario: pipeline/stage-engine / Round start is timestamped
    def "records startedAt on a DecisionNeeded round taken when the round began"() {
        given: 'the clock is at a known begin instant and the executor asks a human'
        def begin = Instant.parse('2026-07-16T09:30:00Z')
        clock.advance(Duration.between(clock.instant(), begin))
        def stageDef = stage('build', 3, [builtin('files_exist')])
        executor.scripted << ExecutionResult.decisionNeeded(UntrustedText.agent('which db?'), [
            UntrustedText.agent('pg'),
            UntrustedText.agent('mysql')
        ],
        ExecutorUsage.none(), new ToolTrace(new AttemptKey('TASK-1', 'build', 0), []), [])

        when: 'the run is driven'
        def outcome = new Engine().run(pipeline(stageDef), CONTEXT, StartStates.at('build'), WORKSPACE, ports())

        then: 'the DecisionNeeded round records the begin instant'
        def record = outcome.finalState().attempts()[0]
        record.result() == AttemptRecord.Result.DECISION_NEEDED
        record.startedAt() == begin

        and: 'FR5 of make-checkpoint-gate-durable: the round carries the question and options as its stop'
        record.stop() == new Stop.DecisionNeeded(UntrustedText.agent('which db?'),
                ConsultOptions.ofGnome([
                    UntrustedText.agent('pg'),
                    UntrustedText.agent('mysql')
                ]))
        def report = outcome.report() as EscalationReport.DecisionNeeded
        record.stop() == new Stop.DecisionNeeded(report.question(), report.options())
    }

    // FR15: across multiple rounds of one stage, each round's startedAt is the Clock reading taken
    //     when THAT round began — the clock advances between rounds and each record captures its own.
    // Scenario: pipeline/stage-engine / Round start is timestamped
    def "records each round's own begin instant as the clock advances between rounds"() {
        given: 'a stage that fails its check twice then passes on the third round'
        clock.advance(Duration.between(clock.instant(), Instant.parse('2026-07-16T10:00:00Z')))
        def stageDef = stage('build', 5, [builtin('files_exist')])
        executor.scripted << completed(ExecutorUsage.none())
        executor.scripted << completed(ExecutorUsage.none())
        executor.scripted << completed(ExecutorUsage.none())
        builtinRunner.scripted << new Verdict.Fail([])
        builtinRunner.scripted << new Verdict.Fail([])
        builtinRunner.scripted << new Verdict.Pass(null, [])
        // each round advances the clock one minute during its verification, so each round begins later
        builtinRunner.onRun = { check, workspace ->
            clock.advance(Duration.ofMinutes(1))
        }

        when: 'the run is driven to a pass'
        new Engine().run(pipeline(stageDef), CONTEXT, StartStates.at('build'), WORKSPACE, ports())

        then: 'three rounds were recorded, each carrying the begin instant of its own round'
        // the third round passes and advances (resetting finalState().attempts()); the last persisted
        // entry captured the pre-advancement state carrying all three rounds.
        def attempts = persistence.entries.last().state.attempts()
        attempts.size() == 3
        attempts[0].startedAt() == Instant.parse('2026-07-16T10:00:00Z')
        attempts[1].startedAt() == Instant.parse('2026-07-16T10:01:00Z')
        attempts[2].startedAt() == Instant.parse('2026-07-16T10:02:00Z')
    }
}
