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
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * Engine pre-flight, task 5.1 — the entry point run(definition, context, state,
 * workspace, ports) before any stage attempt runs (FR1). Covers the three pre-flight
 * terminals that reach neither the executor nor the persistence port: an immediate
 * Completed from PipelineEnd (FR8), a PipelineMismatch escalation for a stale AtStage
 * name (FR9), and an AttemptsExhausted escalation when attemptsUsed >= the resolved
 * limit on entry (FR5) — each still emitting the RunStarted and TaskFinished bookends
 * (FR12). The stage attempt loop (task 5.2) is out of scope here. Implements FR1, FR5,
 * FR8, FR9, FR12 of add-stage-engine.
 */
class EngineSpec extends Specification {

    static final def WORKSPACE = new FakeWorkspace()
    static final def CONTEXT = new TaskContext('TASK-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])

    def executor = new ScriptedExecutor()
    def persistence = new InMemoryAttemptPersistence()
    def listener = new RecordingEventListener()
    def clock = new VirtualClock()
    def sleeper = new VirtualSleeper(clock)

    EnginePorts ports() {
        new EnginePorts(CheckRouting.of(executor, new ScriptedCheckRounds(), new ScriptedCheckRounds(), new ScriptedCheckRounds()), listener, persistence, VirtualTimeEquipment.on(clock, sleeper), RoundIdentity.inPlace())
    }

    static StageDefinition stage(String name, int attemptLimit) {
        new StageDefinition(name, 'purpose', [], [],
        new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [], new AutonomyLimits(attemptLimit), AdvancementMode.AUTO)
    }

    static PipelineDefinition pipeline(StageDefinition... stages) {
        new PipelineDefinition('1', new AutonomyLimits(3), stages.toList())
    }

    // FR8: a run positioned at PipelineEnd completes immediately without touching the
    //      executor or persistence port, framed by RunStarted and TaskFinished
    def "returns Completed immediately from a PipelineEnd position"() {
        given: 'a state parked at the pipeline end'
        def state = StartStates.inFirstVisit(new Position.PipelineEnd(), 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none())

        when: 'the run is driven'
        def outcome = new Engine().run(pipeline(stage('build', 3)), CONTEXT, state, WORKSPACE, ports())

        then: 'the outcome is Completed carrying the entry state'
        outcome instanceof TaskOutcome.Completed
        outcome.finalState().is(state)

        and: 'no execution or persistence port was reached'
        executor.requests.isEmpty()
        persistence.entries.isEmpty()

        and: 'exactly the RunStarted then TaskFinished bookends fired'
        listener.events.size() == 2
        listener.events[0] instanceof EngineEvent.RunStarted
        listener.events[1] instanceof EngineEvent.TaskFinished
    }

    // FR9: an AtStage position naming a stage absent from the pipeline escalates as a
    //      PipelineMismatch before any execution or persistence port call
    // Scenario: pipeline/stage-engine / Stale position
    def "escalates a stale AtStage position as PipelineMismatch"() {
        given: 'a state at a stage the pipeline no longer declares'
        def state = StartStates.at('gone')

        when: 'the run is driven against a pipeline without that stage'
        def outcome = new Engine().run(pipeline(stage('build', 3)), CONTEXT, state, WORKSPACE, ports())

        then: 'the outcome is Escalated(PipelineMismatch) naming the stale stage'
        outcome instanceof TaskOutcome.Escalated
        outcome.finalState().is(state)
        outcome.report() instanceof EscalationReport.PipelineMismatch
        outcome.report().cause().stage().forLog() == 'gone'

        and: 'no execution or persistence port was reached'
        executor.requests.isEmpty()
        persistence.entries.isEmpty()

        and: 'the RunStarted and TaskFinished bookends still fired'
        listener.events.size() == 2
        listener.events[0] instanceof EngineEvent.RunStarted
        listener.events[1] instanceof EngineEvent.TaskFinished
    }

    // FR5: attemptsUsed already at the resolved limit on entry escalates as
    //      AttemptsExhausted carrying that limit, before any port work
    // Scenario: pipeline/stage-engine / Stops without a recorded round are unchanged
    def "escalates AttemptsExhausted when attemptsUsed is at the limit on entry"() {
        given: 'a state at a 2-attempt stage with both attempts already burned'
        def state = StartStates.inFirstVisit(new Position.AtStage('build'), 2, [], UsageSnapshot.EMPTY, ExecutorVersions.none())

        when: 'the run is driven'
        def outcome = new Engine().run(pipeline(stage('build', 2)), CONTEXT, state, WORKSPACE, ports())

        then: 'the outcome is Escalated(AttemptsExhausted) carrying the resolved limit'
        outcome instanceof TaskOutcome.Escalated
        outcome.finalState().is(state)
        outcome.report() instanceof EscalationReport.AttemptsExhausted
        outcome.report().limit() == 2

        and: 'no execution or persistence port was reached'
        executor.requests.isEmpty()
        persistence.entries.isEmpty()

        and: 'the RunStarted and TaskFinished bookends still fired'
        listener.events.size() == 2
        listener.events[0] instanceof EngineEvent.RunStarted
        listener.events[1] instanceof EngineEvent.TaskFinished
    }

    // FR12: RunStarted carries the entry position and attemptsUsed; TaskFinished carries
    //       the terminal outcome — payloads verified end to end
    def "emits RunStarted with the entry position and attemptsUsed and TaskFinished with the outcome"() {
        given: 'a state at the limit so the run terminates in pre-flight'
        def state = StartStates.inFirstVisit(new Position.AtStage('build'), 2, [], UsageSnapshot.EMPTY, ExecutorVersions.none())

        when: 'the run is driven'
        def outcome = new Engine().run(pipeline(stage('build', 2)), CONTEXT, state, WORKSPACE, ports())

        then: 'RunStarted carries the task id, entry position and entry attemptsUsed'
        def started = listener.events[0] as EngineEvent.RunStarted
        started.taskId() == 'TASK-1'
        started.position() == new Position.AtStage('build')
        started.attemptsUsed() == 2

        and: 'TaskFinished carries the task id and the very outcome returned'
        def finished = listener.events[1] as EngineEvent.TaskFinished
        finished.taskId() == 'TASK-1'
        finished.outcome().is(outcome)
    }

    // FR5 of fix-untruthful-operator-reports (D2): RunStarted carries the totals the run starts
    //     from — empty for a fresh task, the recorded totals for a resumed one
    def "RunStarted carries the usage totals of the state the run resumes from"() {
        given: 'a state at the limit holding the given totals'
        def state = StartStates.inFirstVisit(new Position.AtStage('build'), 2, [], totals, ExecutorVersions.none())

        when: 'the run is driven'
        new Engine().run(pipeline(stage('build', 2)), CONTEXT, state, WORKSPACE, ports())

        then: 'the run start carries exactly those totals'
        (listener.events[0] as EngineEvent.RunStarted).totals() == totals

        where:
        totals << [
            UsageSnapshot.EMPTY,
            new UsageSnapshot(
            [(ExecutorRole.TRANSFORM): ['m': new TokenUsage(10, 20, 0, 0)]],
            new UsageCost(new BigDecimal('0.5'), [:], true), 3, null)
        ]
    }

    // FR1 of make-checkpoint-gate-durable: the MANUAL arm returns exactly the state the passing
    //      round persisted — held at the gate, the passing round still recorded — no advance
    // Scenario: pipeline/stage-engine / The gate position rides the passing round's commit
    def "a passing manual stage pauses with the persisted state unchanged"() {
        given: 'a single manual stage with a vacuously-passing verify chain'
        def manual = new StageDefinition('build', 'purpose', [], [],
        new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [], new AutonomyLimits(3), AdvancementMode.MANUAL)
        executor.scripted << ExecutionResult.completed(ExecutorUsage.none(),
                new ToolTrace(new AttemptKey('TASK-1', 'build', 0), []), [])

        when: 'the run is driven'
        def outcome = new Engine().run(pipeline(manual), CONTEXT, StartStates.at('build'), WORKSPACE, ports())

        then: 'the outcome is Paused carrying the very state the round persisted'
        outcome instanceof TaskOutcome.Paused
        persistence.entries.size() == 1
        outcome.finalState() == persistence.entries[0].state
        outcome.finalState().position() == new Position.AwaitingApproval('build')
        outcome.finalState().attempts()*.result() == [AttemptRecord.Result.PASSED]
    }
}
