package com.github.oinsio.gnomish.domain.engine

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.domain.engine.fake.CheckRouting
import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedCheckRounds
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualSleeper
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.AttemptDelivery
import com.github.oinsio.gnomish.domain.engine.port.DiskHeadroom
import com.github.oinsio.gnomish.domain.engine.port.DiskThresholds
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskProbe
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskRefusedException
import com.github.oinsio.gnomish.domain.engine.port.VerifyChainEnd
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR15 of harden-verification-integrity, design D17 as amended 2026-12-04: the engine asks the run's
 * free-space probe once a round ended with a failed result — its executor's, in every class, or a
 * check's, failed or unable to verify — before the round is recorded. Driven through {@link Engine}
 * over scripted ports and a faked probe, data-driven over (outcome, headroom): with enough room and
 * with an unreadable probe the run ends as it did before the gate; under the thresholds the run
 * leaves the engine with the refusal and nothing committed. A pass, a question and a pending no one
 * can poll ask nothing. The advisory non-pass under an overall pass is {@code FailedRoundGateSpec}'s;
 * the pickups that follow a refusal, on a real bare origin, are {@code FailedRoundDiskResumeSpec}'s.
 */
class FailedRoundDiskGateSpec extends Specification {

    static final def CONTEXT = new TaskContext('TASK-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])
    static final AttemptKey KEY = new AttemptKey('TASK-1', 'build', 0)
    static final DiskHeadroom ROOM = new DiskHeadroom(900, 1000, 900, 1000, DiskThresholds.DEFAULTS)
    static final DiskHeadroom FULL = new DiskHeadroom(10, 1000, 900, 1000, DiskThresholds.DEFAULTS)

    def executor = new ScriptedExecutor()
    def commandRunner = new ScriptedCheckRounds()
    def persistence = new InMemoryAttemptPersistence()
    int reads = 0

    RuntimeDiskProbe probe(String headroom) {
        def read = {
            ->
            reads++
            if (headroom == 'unreadable') {
                throw new IllegalStateException('the runtime answered nothing readable')
            }
            headroom == 'under' ? FULL : ROOM
        }
        read as RuntimeDiskProbe
    }

    TaskOutcome run(String headroom) {
        def clock = new VirtualClock()
        def ports = new EnginePorts(CheckRouting.of(executor, new ScriptedCheckRounds(), commandRunner, new ScriptedCheckRounds()),
                new RecordingEventListener(), persistence, VirtualTimeEquipment.on(clock, new VirtualSleeper(clock)),
                AttemptDelivery.assumedDelivered(), DescribedExecutors.none(), RoundIdentity.inPlace(), PendingBounds.DEFAULTS,
                VerifyChainEnd.unscoped(), probe(headroom))
        def stage = new StageDefinition('build', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [
            VerifyChecks.command('./gradlew test')
        ], new AutonomyLimits(1), AdvancementMode.AUTO)
        new Engine().run(new PipelineDefinition('1', new AutonomyLimits(1), [stage]), CONTEXT, StartStates.at('build'),
        new FakeWorkspace(), ports)
    }

    static ExecutionResult failed(ExecutionResult.FailureClass failureClass) {
        new ExecutionResult(new ExecutionResult.Failed(failureClass, UntrustedText.agent('it broke'), [], null),
        null, ExecutorUsage.none(), new ToolTrace(KEY, []), [])
    }

    /** Scripts the round: an executor result or throw, or a completed round and its check's verdict. */
    void scripts(String round) {
        def trace = new ToolTrace(KEY, [])
        def completed = ExecutionResult.completed(ExecutorUsage.none(), trace, [])
        switch (round) {
            case 'executor failed/quality': executor.scripted << failed(ExecutionResult.FailureClass.QUALITY); break
            case 'executor failed/infrastructure': executor.scripted << failed(ExecutionResult.FailureClass.INFRASTRUCTURE); break
            case 'executor failed/limit': executor.scripted << failed(ExecutionResult.FailureClass.LIMIT); break
            case 'executor threw': executor.toThrow = new IllegalStateException('the executor could not start'); break
            case 'check failed': executor.scripted << completed; commandRunner.scripted << new Verdict.Fail([]); break
            case 'check could not verify': executor.scripted << completed
                commandRunner.scripted << new Verdict.CannotVerify(UntrustedText.factory('ci down'), UntrustedText.factory(''))
                break
            case 'a pass': executor.scripted << completed; commandRunner.scripted << new Verdict.Pass(null, []); break
            case 'a question': executor.scripted << ExecutionResult.decisionNeeded(UntrustedText.agent('which?'), [],
                ExecutorUsage.none(), trace, []); break
            case 'a pending no one can poll':
                executor.scripted << new ExecutionResult(ScriptedCheckRounds.pending(), null, ExecutorUsage.none(), trace, [])
        }
    }

    // Scenario: pipeline/stage-engine / A failure with enough free space keeps its class
    // Scenario: pipeline/stage-engine / A free-space probe that cannot be read leaves the failure its class
    def "FR15: #failure with the probe #headroom asks it once and ends as before, #report"() {
        given:
        scripts(failure)
        def logs = LogCaptureSupport.attach(RoundFailures, Level.DEBUG)

        when:
        def outcome = run(headroom)

        then: 'the probe was asked once, and the failure kept its class: its escalation and its record as before'
        reads == 1
        outcome instanceof TaskOutcome.Escalated
        (outcome as TaskOutcome.Escalated).report().getClass().simpleName == report
        persistence.entries.size() == (result == null ? 0 : 1)
        result == null || persistence.entries.last().state.attempts().last().result() == result

        and: 'an unreadable probe said so once, naming the round; a reading said nothing'
        def unread = logs.list.findAll {
            it.formattedMessage.startsWith(OperatorEvent.FAILED_ROUND_DISK_PROBE_UNREAD.head())
        }
        unread.size() == (headroom == 'unreadable' ? 1 : 0)
        unread.every {
            it.level == Level.WARN && it.formattedMessage.contains(KEY.toString())
        }

        cleanup:
        logs?.detach()

        where:
        failure | headroom | report | result
        'executor failed/quality' | 'sufficient' | 'AttemptsExhausted' | AttemptRecord.Result.QUALITY_FAILURE
        'executor failed/infrastructure' | 'sufficient' | 'CannotExecute' | null
        'executor failed/limit' | 'sufficient' | 'BudgetExhausted' | AttemptRecord.Result.BUDGET_EXHAUSTED
        'executor threw' | 'sufficient' | 'CannotExecute' | null
        'check failed' | 'sufficient' | 'AttemptsExhausted' | AttemptRecord.Result.QUALITY_FAILURE
        'check could not verify' | 'sufficient' | 'CannotVerify' | AttemptRecord.Result.CANNOT_VERIFY
        'executor failed/quality' | 'unreadable' | 'AttemptsExhausted' | AttemptRecord.Result.QUALITY_FAILURE
        'executor failed/infrastructure' | 'unreadable' | 'CannotExecute' | null
        'executor failed/limit' | 'unreadable' | 'BudgetExhausted' | AttemptRecord.Result.BUDGET_EXHAUSTED
        'executor threw' | 'unreadable' | 'CannotExecute' | null
        'check failed' | 'unreadable' | 'AttemptsExhausted' | AttemptRecord.Result.QUALITY_FAILURE
        'check could not verify' | 'unreadable' | 'CannotVerify' | AttemptRecord.Result.CANNOT_VERIFY
    }

    def "FR15: #failure under the thresholds leaves the engine with the refusal, asked once, nothing committed"() {
        given:
        scripts(failure)

        when:
        run('under')

        then:
        def refused = thrown(RuntimeDiskRefusedException)
        refused.headroom() == FULL
        reads == 1
        persistence.entries.isEmpty()

        where:
        failure << [
            'executor failed/quality',
            'executor failed/infrastructure',
            'executor failed/limit',
            'executor threw',
            'check failed',
            'check could not verify'
        ]
    }

    def "FR15: #round under the thresholds asks nothing and ends as before"() {
        given:
        scripts(round)

        when:
        def outcome = run('under')

        then:
        reads == 0
        expected.isInstance(outcome)

        where:
        round | expected
        'a pass' | TaskOutcome.Completed
        'a question' | TaskOutcome.Escalated
        'a pending no one can poll' | TaskOutcome.Escalated
    }
}
