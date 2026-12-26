package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * The task run's one entry for lifecycle events, {@link TaskRun#handle} (design D8 and D17 of
 * model-task-run-aggregate): one feature per cell of D8's table of the return, one per row 7 and
 * 11 of the state table, one per case of {@code End}, and one per {@link RunRefusal}.
 *
 * <p>Implements FR9, FR14, G5 of model-task-run-aggregate (task 8.1).
 */
class TaskRunSpec extends Specification {

    static final TaskContext CONTEXT = new TaskContext('TASK-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])
    static final Decision REPLY = new Decision('keep it', null, 'alice', null, DecisionScope.TASK)
    static final EscalationReport.DecisionNeeded QUESTION = EscalationKindSpec.SAMPLES[EscalationReport.DecisionNeeded] as EscalationReport.DecisionNeeded
    static final EscalationReport EARLIER = new EscalationReport.AttemptsExhausted(7)
    static final RecordedOutcome ABORTED = new RecordedOutcome.Aborted('TASK-1/build/0', UntrustedText.subprocess('disk full'))
    static final EscalationReport.TransitionStopped STOPPED =
    EscalationKindSpec.SAMPLES[EscalationReport.TransitionStopped] as EscalationReport.TransitionStopped
    static final List<EscalationReport> NOT_ASKING = EscalationKindSpec.SAMPLES.values().findAll {
        !(it instanceof EscalationReport.DecisionNeeded) && !(it instanceof EscalationReport.TransitionStopped)
    }

    static StageDefinition stage(String name, AdvancementMode mode) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [
            VerifyChecks.builtin('files_exist', [:])
        ], new AutonomyLimits(3), mode, false, null)
    }

    static final PipelineDefinition GATED = new PipelineDefinition('1', new AutonomyLimits(3), [
        stage('build', AdvancementMode.MANUAL),
        stage('test', AdvancementMode.AUTO)
    ])

    /** A state in visit 2 with one attempt burned and one consult counted, so a reset shows. */
    static TaskState at(Position position) {
        new TaskState(position, new StageVisit(2, VisitOpening.ADVANCED), 1, [], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], 1)
    }

    static TaskState atBuild() {
        at(new Position.AtStage('build'))
    }

    static TaskState atGate() {
        at(new Position.AwaitingApproval('build'))
    }

    static TaskRun run(TaskState state, RecordedOutcome outcome, boolean owed = true) {
        new TaskRun(CONTEXT, state, outcome, EARLIER, owed)
    }

    // --- D8's table, row "Escalated, a question" ---

    // Scenario: pipeline/stage-engine / A reply on an escalation opens a decided visit
    def "a reply on a question is applied: the decision recorded, a decided visit, the outcome and the mark cleared (row 9)"() {
        given:
        def parked = run(atBuild(), new RecordedOutcome.Escalated(QUESTION))

        when:
        def change = parked.handle(new RunCommand.ReturnWithReply(REPLY, RuleFreeLaw.DEFINITION))

        then:
        change == new RunChange.Applied(new TaskRun(CONTEXT.withDecision(REPLY), atBuild().decided(), null, EARLIER, false))
        def state = (change as RunChange.Applied).run().state()
        state.attemptsUsed() == 0
        state.visit() == new StageVisit(3, VisitOpening.DECIDED)
    }

    // Scenario: pipeline/stage-engine / A bare return of a question leaves the question open
    def "a bare return of a question is still asked, carrying the question, and names no new state (row 15)"() {
        given:
        def parked = run(atBuild(), new RecordedOutcome.Escalated(QUESTION))

        expect:
        parked.handle(new RunCommand.ReturnWithoutReply()) == new RunChange.StillAsked(QUESTION)
    }

    // Scenario: pipeline/stage-engine / A bare return of a stopped transition leaves the question open
    def "a bare return of a stopped transition is still asked, carrying the transition-stopped report, and names no new state (D11 of add-signal-transitions)"() {
        given:
        def parked = run(atBuild(), new RecordedOutcome.Escalated(STOPPED))

        expect:
        parked.handle(new RunCommand.ReturnWithoutReply()) == new RunChange.StillAsked(STOPPED)
    }

    // --- D8's table, row "Escalated, any other kind" ---

    // Scenario: pipeline/stage-engine / A reply on an escalation opens a decided visit
    def "a reply on a #report.class.simpleName escalation is applied as row 9"() {
        given:
        def parked = run(atBuild(), new RecordedOutcome.Escalated(report))

        expect:
        parked.handle(new RunCommand.ReturnWithReply(REPLY, RuleFreeLaw.DEFINITION)) ==
                new RunChange.Applied(new TaskRun(CONTEXT.withDecision(REPLY), atBuild().decided(), null, EARLIER, false))

        where:
        report << NOT_ASKING
    }

    // Scenario: pipeline/stage-engine / A bare return of an escalation that asks no question resumes
    def "a bare return of a #report.class.simpleName escalation resumes in a visit opened resumed (row 10)"() {
        given:
        def parked = run(atBuild(), new RecordedOutcome.Escalated(report))

        when:
        def change = parked.handle(new RunCommand.ReturnWithoutReply())

        then:
        change == new RunChange.Applied(new TaskRun(CONTEXT, atBuild().resumed(), null, EARLIER, false))
        def state = (change as RunChange.Applied).run().state()
        state.attemptsUsed() == 0
        state.visit() == new StageVisit(3, VisitOpening.RESUMED)

        where:
        report << NOT_ASKING
    }

    // --- D8's table, row "Aborted" ---

    // Scenario: pipeline/stage-engine / A reply on an outcome that is no escalation is refused
    def "a reply on an aborted run is refused: the outcome is no escalation"() {
        expect:
        run(atBuild(), ABORTED).handle(new RunCommand.ReturnWithReply(REPLY, RuleFreeLaw.DEFINITION)) ==
                new RunChange.Refused(RunRefusal.NOT_AN_ESCALATION)
    }

    // Scenario: pipeline/stage-engine / A bare return of an abort keeps the state
    def "a bare return of an aborted run is applied with the state as recorded, in the same visit (row 14)"() {
        when:
        def change = run(atBuild(), ABORTED, false).handle(new RunCommand.ReturnWithoutReply())

        then:
        change == new RunChange.Applied(new TaskRun(CONTEXT, atBuild(), null, EARLIER, false))
        (change as RunChange.Applied).run().state().visit() == atBuild().visit()
    }

    // --- D8's table, row "Paused at a position that is no gate" ---

    // Scenario: pipeline/stage-engine / A reply on an outcome that is no escalation is refused
    def "a reply on a pause recorded past its stage is refused: the outcome is no escalation"() {
        expect:
        run(atBuild(), new RecordedOutcome.Paused('plan')).handle(new RunCommand.ReturnWithReply(REPLY, RuleFreeLaw.DEFINITION)) ==
                new RunChange.Refused(RunRefusal.NOT_AN_ESCALATION)
    }

    def "a bare return of a pause recorded past its stage is applied with the state as recorded (row 14)"() {
        expect:
        run(atBuild(), new RecordedOutcome.Paused('plan')).handle(new RunCommand.ReturnWithoutReply()) ==
                new RunChange.Applied(new TaskRun(CONTEXT, atBuild(), null, EARLIER, false))
    }

    // --- D8's table, row "Paused at its gate, Completed, none" ---

    // Scenario: pipeline/stage-engine / A reply on an outcome that is no escalation is refused
    def "a reply on #what is refused with #refusal"() {
        expect:
        run(state, outcome).handle(new RunCommand.ReturnWithReply(REPLY, RuleFreeLaw.DEFINITION)) == new RunChange.Refused(refusal)

        where:
        what | state | outcome || refusal
        'a completed run' | at(new Position.PipelineEnd()) | new RecordedOutcome.Completed() || RunRefusal.NOT_AN_ESCALATION
        'a run with no outcome' | atBuild() | null || RunRefusal.NO_OUTCOME
    }

    def "a bare return of #what is refused with #refusal"() {
        expect:
        run(state, outcome).handle(new RunCommand.ReturnWithoutReply()) == new RunChange.Refused(refusal)

        where:
        what | state | outcome || refusal
        'a pause at its gate' | atGate() | new RecordedOutcome.Paused('build') || RunRefusal.NOT_AN_ESCALATION
        'a completed run' | at(new Position.PipelineEnd()) | new RecordedOutcome.Completed() || RunRefusal.NOT_AN_ESCALATION
        'a run with no outcome' | atBuild() | null || RunRefusal.NO_OUTCOME
    }

    // --- Every kind, both returns ---

    // Scenario: pipeline/stage-engine / Every escalation kind has an answer to both returns
    def "#kind.simpleName has exactly one answer to a reply and one to a bare return"() {
        given:
        def parked = run(atBuild(), new RecordedOutcome.Escalated(EscalationKindSpec.SAMPLES[kind]))

        when:
        def withReply = parked.handle(new RunCommand.ReturnWithReply(REPLY, RuleFreeLaw.DEFINITION))
        def withoutReply = parked.handle(new RunCommand.ReturnWithoutReply())

        then: 'a reply is applied for every kind; a bare return is still asked exactly where a reply is required'
        withReply instanceof RunChange.Applied
        withoutReply.getClass() == (TaskRun.replyRequired(EscalationKindSpec.SAMPLES[kind]) ? RunChange.StillAsked : RunChange.Applied)

        where:
        kind << EscalationReport.permittedSubclasses.toList()
    }

    def "replyRequired is true for a question and a stopped transition alone: #kind.simpleName"() {
        expect:
        TaskRun.replyRequired(EscalationKindSpec.SAMPLES[kind]) ==
                (kind in [
                    EscalationReport.DecisionNeeded,
                    EscalationReport.TransitionStopped
                ])

        where:
        kind << EscalationReport.permittedSubclasses.toList()
    }

    // --- Row 7: the arbiter's decision ---

    def "row 7: an arbiter's decision with no outcome recorded opens a decided visit and records the decision"() {
        given:
        def live = new TaskRun(CONTEXT, atBuild(), null, EARLIER, false)

        expect:
        live.handle(new RunCommand.ArbiterDecided(REPLY, RuleFreeLaw.DEFINITION)) ==
                new RunChange.Applied(new TaskRun(CONTEXT.withDecision(REPLY), atBuild().decided(), null, EARLIER, false))
    }

    def "an arbiter's decision is refused while an outcome is recorded"() {
        expect:
        run(atBuild(), outcome).handle(new RunCommand.ArbiterDecided(REPLY, RuleFreeLaw.DEFINITION)) == new RunChange.Refused(RunRefusal.OUTCOME_RECORDED)

        where:
        outcome << [
            new RecordedOutcome.Escalated(QUESTION),
            ABORTED
        ]
    }

    // --- Row 11: the approval ---

    def "row 11: an approval at its gate moves past it in a visit opened approved, the outcome and the mark cleared"() {
        given:
        def paused = run(atGate(), new RecordedOutcome.Paused('build'))

        when:
        def change = paused.handle(new RunCommand.Approve(new Position.AwaitingApproval('build'), GATED))

        then:
        change == new RunChange.Applied(new TaskRun(CONTEXT, atGate().approved(GATED), null, EARLIER, false))
        (change as RunChange.Applied).run().state().position() == new Position.AtStage('test')
    }

    def "an approval away from its gate is refused: #what"() {
        expect:
        run(state, new RecordedOutcome.Paused('build')).handle(new RunCommand.Approve(new Position.AwaitingApproval('build'), GATED)) ==
                new RunChange.Refused(RunRefusal.NOT_AT_GATE)

        where:
        what | state
        'at the stage' | atBuild()
        'at another gate' | at(new Position.AwaitingApproval('test'))
        'at the end' | at(new Position.PipelineEnd())
    }

    // --- End: the outcome of a run ---

    def "End records a #outcome.class.simpleName with the mark #expectedMark when the tracker write is #write"() {
        given:
        def live = new TaskRun(CONTEXT, atBuild(), null, EARLIER, false)

        expect:
        live.handle(new RunCommand.End(outcome, write)) ==
                new RunChange.Applied(new TaskRun(CONTEXT, atBuild(), outcome, EARLIER, expectedMark))

        where:
        outcome | write || expectedMark
        new RecordedOutcome.Completed() | TrackerWrite.OWED || true
        new RecordedOutcome.Completed() | TrackerWrite.NONE || false
        new RecordedOutcome.Paused('build') | TrackerWrite.OWED || true
        new RecordedOutcome.Paused('build') | TrackerWrite.NONE || false
        ABORTED | TrackerWrite.OWED || false
        ABORTED | TrackerWrite.NONE || false
    }

    def "End of an escalation replaces the last escalation, with the mark #expectedMark when the write is #write"() {
        given:
        def live = new TaskRun(CONTEXT, atBuild(), null, EARLIER, false)

        expect:
        live.handle(new RunCommand.End(new RecordedOutcome.Escalated(QUESTION), write)) ==
                new RunChange.Applied(new TaskRun(CONTEXT, atBuild(), new RecordedOutcome.Escalated(QUESTION), QUESTION, expectedMark))

        where:
        write || expectedMark
        TrackerWrite.OWED || true
        TrackerWrite.NONE || false
    }

    def "End of an outcome that is no escalation carries the last escalation, none included"() {
        given:
        def live = new TaskRun(CONTEXT, atBuild(), null, last, false)

        expect:
        (live.handle(new RunCommand.End(ABORTED, TrackerWrite.OWED)) as RunChange.Applied).run().lastEscalation() == last

        where:
        last << [EARLIER, null]
    }

    def "End of the outcome the run already records, with the same mark, is unchanged"() {
        given:
        def recorded = new TaskRun(CONTEXT, atBuild(), outcome, last, owed)

        expect:
        recorded.handle(new RunCommand.End(outcome, write)) == new RunChange.Unchanged(recorded)

        where:
        outcome | last | owed | write
        new RecordedOutcome.Escalated(QUESTION) | QUESTION | true | TrackerWrite.OWED
        new RecordedOutcome.Escalated(QUESTION) | QUESTION | false | TrackerWrite.NONE
        ABORTED | EARLIER | false | TrackerWrite.OWED
        new RecordedOutcome.Completed() | null | true | TrackerWrite.OWED
    }

    def "End of the recorded outcome with another mark, or of another outcome, is applied"() {
        given:
        def recorded = new TaskRun(CONTEXT, atBuild(), new RecordedOutcome.Escalated(QUESTION), QUESTION, false)

        expect:
        recorded.handle(new RunCommand.End(outcome, write)) ==
                new RunChange.Applied(new TaskRun(CONTEXT, atBuild(), outcome, QUESTION, expectedMark))

        where:
        outcome | write || expectedMark
        new RecordedOutcome.Escalated(QUESTION) | TrackerWrite.OWED || true
        new RecordedOutcome.Completed() | TrackerWrite.NONE || false
    }

    // --- One feature per RunRefusal ---

    def "every refusal has a feature: #refusal"() {
        expect:
        run(state, outcome).handle(command) == new RunChange.Refused(refusal)

        where:
        refusal | state | outcome | command
        RunRefusal.NO_OUTCOME | atBuild() | null | new RunCommand.ReturnWithoutReply()
        RunRefusal.NOT_AT_GATE | atBuild() | new RecordedOutcome.Paused('build') | new RunCommand.Approve(new Position.AwaitingApproval('build'), GATED)
        RunRefusal.NOT_AN_ESCALATION | at(new Position.PipelineEnd()) | new RecordedOutcome.Completed() | new RunCommand.ReturnWithReply(REPLY, RuleFreeLaw.DEFINITION)
        RunRefusal.OUTCOME_RECORDED | atBuild() | new RecordedOutcome.Escalated(QUESTION) | new RunCommand.ArbiterDecided(REPLY, RuleFreeLaw.DEFINITION)
        RunRefusal.REPLY_AT_GATE | atGate() | new RecordedOutcome.Escalated(QUESTION) | new RunCommand.ReturnWithReply(REPLY, RuleFreeLaw.DEFINITION)
    }

    def "the refusals are exactly the four of design D17 and the reply at a gate"() {
        expect:
        RunRefusal.values().toList() == [
            RunRefusal.NO_OUTCOME,
            RunRefusal.NOT_AT_GATE,
            RunRefusal.NOT_AN_ESCALATION,
            RunRefusal.OUTCOME_RECORDED,
            RunRefusal.REPLY_AT_GATE
        ]
    }

    // --- The run as a value: compared by its five values (a final class, not a record; hcoles/pitest#1285) ---

    static TaskRun base() {
        new TaskRun(CONTEXT, atBuild(), ABORTED, EARLIER, true)
    }

    def "a run equals a run of the same five values, with the same hash"() {
        given:
        def same = new TaskRun(CONTEXT, atBuild(), ABORTED, EARLIER, true)

        expect:
        base() == same
        base().hashCode() == same.hashCode()
        base().equals(base())
        !base().equals(null)
        !base().equals('a run')
    }

    def "a run differs from one whose #component differs, and so does its hash"() {
        expect:
        !base().equals(other)
        base().hashCode() != other.hashCode()

        where:
        component | other
        'context' | new TaskRun(CONTEXT.withDecision(REPLY), atBuild(), ABORTED, EARLIER, true)
        'state' | new TaskRun(CONTEXT, at(new Position.AtStage('test')), ABORTED, EARLIER, true)
        'outcome' | new TaskRun(CONTEXT, atBuild(), new RecordedOutcome.Completed(), EARLIER, true)
        'last escalation' | new TaskRun(CONTEXT, atBuild(), ABORTED, QUESTION, true)
        'mark' | new TaskRun(CONTEXT, atBuild(), ABORTED, EARLIER, false)
    }

    def "the accessors answer the five values, and the text names each"() {
        given:
        def run = base()

        expect:
        run.context().is(CONTEXT)
        run.state() == atBuild()
        run.outcome().is(ABORTED)
        run.lastEscalation().is(EARLIER)
        run.trackerWriteOwed()
        !new TaskRun(CONTEXT, atBuild(), null, null, false).trackerWriteOwed()
        run.toString() == "TaskRun[context=${CONTEXT}, state=${atBuild()}, outcome=${ABORTED}, lastEscalation=${EARLIER}, trackerWriteOwed=true]".toString()
    }
}
