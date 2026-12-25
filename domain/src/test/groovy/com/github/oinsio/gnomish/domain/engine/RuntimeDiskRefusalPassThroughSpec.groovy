package com.github.oinsio.gnomish.domain.engine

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
import com.github.oinsio.gnomish.domain.engine.port.DiskHeadroom
import com.github.oinsio.gnomish.domain.engine.port.DiskThresholds
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskRefusedException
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
 * FR14 of harden-verification-integrity, design D17 as amended 2026-12-02: the runtime-disk refusal
 * is the run's operator precondition wherever a box is created, so the engine's two catch-alls — a
 * round's open in the round runner and a check's dispatch in the verify orchestrator — rethrow it by
 * its type before they classify anything. The run leaves the engine with the refusal itself: no
 * cannot-execute escalation, no cannot-verify verdict, no attempt recorded, and no ERROR line of
 * either catch-all.
 */
class RuntimeDiskRefusalPassThroughSpec extends Specification {

    static final def WORKSPACE = new FakeWorkspace()
    static final def CONTEXT = new TaskContext('TASK-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])

    def executor = new ScriptedExecutor()
    def builtinRunner = new ScriptedCheckRounds()
    def commandRunner = new ScriptedCheckRounds()
    def persistence = new InMemoryAttemptPersistence()
    def listener = new RecordingEventListener()
    def clock = new VirtualClock()

    static RuntimeDiskRefusedException refusal() {
        new RuntimeDiskRefusedException(new DiskHeadroom(1, 1000, 1, 1000, DiskThresholds.DEFAULTS))
    }

    EnginePorts ports() {
        new EnginePorts(CheckRouting.of(executor, builtinRunner, commandRunner, new ScriptedCheckRounds()),
                listener, persistence, VirtualTimeEquipment.on(clock, new VirtualSleeper(clock)), RoundIdentity.inPlace())
    }

    static PipelineDefinition pipeline() {
        new PipelineDefinition('1', new AutonomyLimits(5), [
            new StageDefinition('build', 'purpose', [], [],
            new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
            'instructions.md', [
                VerifyChecks.command('./gradlew test'),
                VerifyChecks.builtin('files_exist', [:])
            ], new AutonomyLimits(5), AdvancementMode.AUTO)
        ])
    }

    def "a round whose box was refused leaves the engine with the refusal: nothing recorded, nothing escalated"() {
        given:
        def refused = refusal()
        executor.toThrow = refused
        def logs = LogCaptureSupport.attach(RoundFailures)

        when:
        new Engine().run(pipeline(), CONTEXT, StartStates.at('build'), WORKSPACE, ports())

        then:
        def thrown = thrown(RuntimeDiskRefusedException)
        thrown.is(refused)
        persistence.entries.isEmpty()
        commandRunner.calls.isEmpty()
        !logs.list.any {
            it.formattedMessage.startsWith(OperatorEvent.EXECUTOR_THREW.head())
        }

        cleanup:
        logs?.detach()
    }

    // The round registered and its box stopped by its close (design D13); the refusal leaves before
    // any verdict or state write, so the round stays the "round not closed" shape the next pickup
    // re-verifies from its attempt commit.
    // FR14: the engine half of the mid-run case; the whole scenario on a real daemon is
    //     RuntimeDiskMidRunE2ESpec.
    def "a check whose box was refused leaves the engine with the refusal: no verdict, no attempt burned, no later check"() {
        given: 'the round completes, and the first check meets the refusal at its box'
        def refused = refusal()
        executor.scripted << completed()
        commandRunner.toThrow = refused
        def logs = LogCaptureSupport.attach(VerifyOrchestrator)

        when:
        new Engine().run(pipeline(), CONTEXT, StartStates.at('build'), WORKSPACE, ports())

        then: 'the refusal itself, never a cannot-verify'
        def thrown = thrown(RuntimeDiskRefusedException)
        thrown.is(refused)
        !logs.list.any {
            it.formattedMessage.startsWith(OperatorEvent.CHECK_ADAPTER_THREW.head())
        }

        and: 'no attempt was recorded and the chain stopped at the refused check'
        persistence.entries.every { it.state.attempts().isEmpty() }
        builtinRunner.calls.isEmpty()

        cleanup:
        logs?.detach()
    }

    static ExecutionResult completed() {
        ExecutionResult.completed(ExecutorUsage.none(), new ToolTrace(new AttemptKey('TASK-1', 'build', 0), []), [])
    }
}
