package com.github.oinsio.gnomish.adapter.engine

import com.github.oinsio.gnomish.app.port.CheckpointApprovalRefusedException
import com.github.oinsio.gnomish.app.port.LifecycleRefusal
import com.github.oinsio.gnomish.app.port.ResumedWriteRefusedException
import com.github.oinsio.gnomish.domain.engine.AttemptKey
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
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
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
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * FR14, G2 of model-task-run-aggregate (design D23, task 9.3a): a run with no task branch keeps its
 * task run in memory, and {@link InMemoryLifecycleEvents} applies an event there by the rule a
 * branch write applies, {@code TaskRun.handle}. The medium in memory is the pair of this class and
 * the run's {@link InMemoryAttemptPersistence}: the state is the last one either recorded, the rest
 * of the run is what the last applied event kept.
 */
class InMemoryLifecycleEventsSpec extends Specification {

    static final String TASK = 'T-1'
    static final TaskContext CONTEXT = new TaskContext(TASK, UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])
    static final Position.AwaitingApproval GATE = new Position.AwaitingApproval('implement')
    static final EscalationReport SPENT = new EscalationReport.AttemptsExhausted(3)
    static final EscalationReport QUESTION = new EscalationReport.DecisionNeeded(UntrustedText.agent('Ship it?'),
    ConsultOptions.ofGnome([UntrustedText.agent('yes')]))
    static final Decision REPLY = new Decision('ship it', 'implement', 'alice', Instant.parse('2026-12-18T10:00:00Z'),
    DecisionScope.TASK)
    static final Decision ARBITER = new Decision('take the first', 'implement', 'arbiter', Instant.parse('2026-12-18T11:00:00Z'),
    DecisionScope.TASK)
    static final RecordedOutcome ABORTED = new RecordedOutcome.Aborted('T-1/implement/0', UntrustedText.subprocess('disk full'))

    static StageDefinition stage(String name, AdvancementMode mode) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [], new AutonomyLimits(5), mode)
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

    def medium = new InMemoryAttemptPersistence()

    /** The run the medium holds after {@code before}, asked by the rule itself: the expected answer's source. */
    static TaskRun runAfter(TaskState start, List<RunCommand> before) {
        before.inject(new TaskRun(CONTEXT, start, null, null, false)) { TaskRun run, RunCommand command ->
            (run.handle(command) as RunChange.Applied).run()
        }
    }

    def "FR14: #event is answered with what the run answers, read from what the medium holds"() {
        given:
        def events = new InMemoryLifecycleEvents(CONTEXT, start, medium)
        before.each {
            assert events.apply(TASK, it) instanceof RunChange.Applied
        }

        expect:
        events.apply(TASK, command) == runAfter(start, before).handle(command)

        where:
        event | start | before | command
        'a reply on an escalation' | atStage() | [
            end(new RecordedOutcome.Escalated(QUESTION))
        ] | Replies.returned(REPLY, RuleFreeLaw.DEFINITION)
        'a bare return of a spent limit' | atStage() | [
            end(new RecordedOutcome.Escalated(SPENT))
        ] | new RunCommand.ReturnWithoutReply()
        'a bare return of a question' | atStage() | [
            end(new RecordedOutcome.Escalated(QUESTION))
        ] | new RunCommand.ReturnWithoutReply()
        "an arbiter's decision" | atStage() | [] | new RunCommand.ArbiterDecided(ARBITER, RuleFreeLaw.DEFINITION)
        'an approval' | atGate() | [
            end(new RecordedOutcome.Paused('implement'))
        ] | new RunCommand.Approve(GATE, PIPELINE)
        'an outcome' | atStage() | [] | end(new RecordedOutcome.Escalated(SPENT))
        'an outcome the run already records' | atStage() | [
            end(new RecordedOutcome.Completed())
        ] | end(new RecordedOutcome.Completed())
    }

    def "FR14: an applied event records its run's state as the last state of the medium"() {
        given:
        def events = new InMemoryLifecycleEvents(CONTEXT, atStage(), medium)

        when:
        def answer = events.apply(TASK, new RunCommand.ArbiterDecided(ARBITER, RuleFreeLaw.DEFINITION)) as RunChange.Applied

        then:
        medium.lastState() == answer.run().state()
        answer.run().state() == atStage().decided()
    }

    def "FR14: an event answered #answer keeps nothing"() {
        given:
        def events = new InMemoryLifecycleEvents(CONTEXT, atStage(), medium)
        events.apply(TASK, end(outcome))
        def held = medium.lastState()

        when:
        def change = events.apply(TASK, command)

        then:
        answer.isInstance(change)
        medium.lastState().is(held)

        and: 'the next event reads the run as the last applied one left it'
        events.apply(TASK, Replies.returned(REPLY, RuleFreeLaw.DEFINITION)) ==
                runAfter(atStage(), [end(outcome)]).handle(Replies.returned(REPLY, RuleFreeLaw.DEFINITION))

        where:
        answer | outcome | command
        RunChange.Unchanged | new RecordedOutcome.Escalated(SPENT) | end(new RecordedOutcome.Escalated(SPENT))
        RunChange.StillAsked | new RecordedOutcome.Escalated(QUESTION) | new RunCommand.ReturnWithoutReply()
    }

    // FR15 of add-signal-transitions: a gate the law cannot open stays as it is
    def "FR15: an approval answered as a mismatch keeps nothing"() {
        given:
        def events = new InMemoryLifecycleEvents(CONTEXT, atGate(), medium)
        def held = medium.lastState()
        def without = new PipelineDefinition('1', new AutonomyLimits(5), [
            stage('verify', AdvancementMode.AUTO)
        ])

        when:
        def change = events.apply(TASK, new RunCommand.Approve(GATE, without))

        then:
        change == new RunChange.Mismatched(new EscalationReport.PipelineMismatch(new MismatchCause.StaleStage(UntrustedText.branchDocument('implement'))))
        medium.lastState().is(held)
    }

    def "FR14: an event after a #write reads the state the medium recorded"() {
        given:
        def events = new InMemoryLifecycleEvents(CONTEXT, atStage(), medium)
        def recorded = StartStates.at('verify')
        persistedBy.call(medium, recorded)

        expect:
        events.apply(TASK, new RunCommand.ArbiterDecided(ARBITER, RuleFreeLaw.DEFINITION)) ==
                new TaskRun(CONTEXT, recorded, null, null, false).handle(new RunCommand.ArbiterDecided(ARBITER, RuleFreeLaw.DEFINITION))

        where:
        write | persistedBy
        'round write' | { InMemoryAttemptPersistence m, TaskState s ->
            m.persist(TASK, s, new ToolTrace(new AttemptKey(TASK, 'verify', 0), []))
        }
        'pending write' | { InMemoryAttemptPersistence m, TaskState s ->
            m.persistPending(TASK, s)
        }
    }

    def "FR14: a second event reads what the first one kept"() {
        given:
        def events = new InMemoryLifecycleEvents(CONTEXT, atStage(), medium)
        def first = events.apply(TASK, end(new RecordedOutcome.Escalated(SPENT), TrackerWrite.NONE)) as RunChange.Applied

        when:
        def second = events.apply(TASK, Replies.returned(REPLY, RuleFreeLaw.DEFINITION)) as RunChange.Applied
        def third = events.apply(TASK, new RunCommand.ArbiterDecided(ARBITER, RuleFreeLaw.DEFINITION)) as RunChange.Applied

        then: 'the return consumed the outcome the first kept and carried its report'
        second.run() == first.run().handle(Replies.returned(REPLY, RuleFreeLaw.DEFINITION)).run()
        second.run().lastEscalation() == SPENT

        and: 'the decision of the arbiter reads the reply the return kept, and the state it recorded'
        third.run() == second.run().handle(new RunCommand.ArbiterDecided(ARBITER, RuleFreeLaw.DEFINITION)).run()
        third.run().context().decisions() == [REPLY, ARBITER]
        medium.lastState() == third.run().state()
    }

    def "FR14: #event is refused with the exception LifecycleRefusal names, and nothing is kept"() {
        given:
        def events = new InMemoryLifecycleEvents(CONTEXT, start, medium)
        before.each { events.apply(TASK, it) }
        def held = medium.lastState()
        def run = runAfter(start, before)
        def expected = LifecycleRefusal.of(TASK, run, (run.handle(command) as RunChange.Refused).refusal(), command)

        when:
        events.apply(TASK, command)

        then:
        def refused = thrown(RuntimeException)
        refused.class == type
        refused.class == expected.class
        refused.message == expected.message

        and: 'the medium holds what it held before'
        medium.lastState().is(held)
        events.apply(TASK, end(new RecordedOutcome.Completed())) == run.handle(end(new RecordedOutcome.Completed()))

        where:
        event | start | before | command | type
        'a return with no outcome' | atStage() | [] | new RunCommand.ReturnWithoutReply() | ResumedWriteRefusedException
        'an approval away from its gate' | atStage() | [] | new RunCommand.Approve(GATE, PIPELINE) | CheckpointApprovalRefusedException
        'a reply on an abort' | atStage() | [end(ABORTED)] | Replies.returned(REPLY, RuleFreeLaw.DEFINITION) | ResumedWriteRefusedException
        'a reply at a gate whose signal line gives no signal' | atGate() | [
            end(new RecordedOutcome.Paused('implement'))
        ] | Replies.returned(REPLY, new UnhonouredLine.OfSignal('Signal: go-back'), PIPELINE) | ResumedWriteRefusedException
        "an arbiter's decision on a parked run" | atStage() | [
            end(new RecordedOutcome.Escalated(SPENT))
        ] | new RunCommand.ArbiterDecided(ARBITER, RuleFreeLaw.DEFINITION) | ResumedWriteRefusedException
    }

    def "FR14: an event of another task is a wiring fault and changes nothing"() {
        given:
        def events = new InMemoryLifecycleEvents(CONTEXT, atStage(), medium)

        when:
        events.apply('T-2', new RunCommand.ArbiterDecided(ARBITER, RuleFreeLaw.DEFINITION))

        then:
        def fault = thrown(IllegalArgumentException)
        fault.message == 'this in-place run holds task "T-1", not "T-2"'
        medium.lastState() == null
    }
}
