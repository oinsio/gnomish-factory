package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.domain.engine.*
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.SignalFindings
import com.github.oinsio.gnomish.domain.pipeline.*
import com.github.oinsio.gnomish.testfixtures.standin.StandIn

/**
 * The no-progress exit over real git on both media (FR14, FR7, NFR-R2 of add-signal-transitions; design
 * D10, D11, row 14 of its state table): a review sends the task back three times with the same blocking
 * finding, and the third firing is refused while the rule's limit of five is not spent. The live stop
 * and the stop a pickup raises from the record are one value: the round's commit holds the findings of
 * the refused firing, and the visits hold those of the two before it.
 *
 * <p>The instance returns the escalation to a caller that records no park, which is what a kill before
 * the park leaves at the register. {@link RefusedTransitionResumeSpec} is the same window for a spent limit.
 */
class NoProgressResumeSpec extends PendingRoundResumeSpecBase {

    static final RuleRef REVISE = new RuleRef('review', new Signal('needs-revision'))
    static final EntryReason BY_STAGE = new EntryReason(REVISE, SignalSource.STAGE)

    /** What the stand-in's answer carries: a blocking finding with a fingerprint, and a note with none. */
    static final VerdictAnswer.Result BLOCKING = new VerdictAnswer.Result(ResultLevel.ERROR,
    new Finding('load may answer null', 'src/Foo.java:12', null), SignalFindings.BLOCKING.fingerprint())
    static final List<VerdictAnswer.Result> FOUND = [
        BLOCKING,
        SignalFindings.PLAIN
    ]

    def setup() {
        script([
            completedAnswer(),
            StandIn.data('executor-result#signal-findings').trim()
        ] * 3)
    }

    // Scenario: pipeline/stage-transitions / The third firing with the same blocking finding parks
    // Scenario: git/git-task-persistence / The refusal of a round's signal rides the round's commit
    // Scenario: git/git-task-persistence / A pickup after the round's commit parks with the same findings
    def "FR14, FR7, NFR-R2: in #mode mode, the third review that finds the same defect stops the task, live and at every pickup of its commit"() {
        given:
        def first = new RecordingEventListener()

        when: 'one instance runs the three rounds of each stage'
        def live = instance(mode, first, null, 'box-a')

        then: 'the stop names the repeated finding alone, and the two firings the rule was followed for'
        stopped(live) == new EscalationReport.TransitionStopped(REVISE, EscalationReport.TransitionStopped.Reason.NO_PROGRESS, 3, [
            new StageVisit(3, VisitOpening.SIGNALLED, Optional.of(BY_STAGE), OptionalInt.empty(), FOUND),
            new StageVisit(5, VisitOpening.SIGNALLED, Optional.of(BY_STAGE), OptionalInt.empty(), FOUND)
        ], [BLOCKING])
        count(first, EngineEvent.TransitionTaken) == 2
        first.events.findAll {
            it instanceof EngineEvent.TransitionRefused
        }*.refused()*.limit() == [
            PositionChoice.Limit.NO_PROGRESS
        ]

        and: 'the round and the refusal are in one commit, and the position, the visit and the counts are those before it'
        def recorded = stateAt(REGISTER)
        def before = stateAt(REGISTER + '^')
        recorded.attempts().last().result() == AttemptRecord.Result.PASSED
        recorded.attempts().last().signal() == Optional.of(REVISE.signal())
        recorded.refusedTransition() == Optional.of(new RefusedSignal(BY_STAGE, FOUND))
        before.refusedTransition().isEmpty()
        before.attempts()*.stage() == ['build']
        recorded.position() == new Position.AtStage('review')
        recorded.position() == before.position()
        recorded.visit() == before.visit()
        recorded.transitions() == before.transitions()

        when: 'two pickups in turn, each of which loses its park too'
        def durable = durable()
        def second = new RecordingEventListener()
        def outcomes = ['box-b', 'box-c'].collect {
            instance(mode, second, recognise(mode), it)
        }

        then: 'each raises the very same stop, and no round ran and nothing was written or announced'
        outcomes.collect { stopped(it) } == [stopped(live)] * 2
        this.durable() == durable
        count(second, EngineEvent.TransitionRefused) == 0
        count(second, EngineEvent.TransitionTaken) == 0
        count(second, EngineEvent.AttemptStarted) == 0

        where:
        mode << ['host', 'container']
    }

    /** What a pickup may not change: the branch, its register, origin and the requests the executor got. */
    private List<Object> durable() {
        [
            tip(),
            gitOutput(clone, 'rev-parse', REGISTER),
            originTip(),
            requests()
        ]
    }

    private static EscalationReport stopped(TaskOutcome outcome) {
        assert outcome instanceof TaskOutcome.Escalated
        outcome.report()
    }

    private static int count(RecordingEventListener listener, Class<? extends EngineEvent> kind) {
        listener.events.count { kind.isInstance(it) }
    }

    /** build, then a review whose rule leads back to build under the default limit of five. */
    @Override
    protected PipelineDefinition pipeline() {
        def revise = new TransitionRule(REVISE.signal(), 'build', [SignalSource.STAGE] as Set, OptionalInt.empty(), Optional.empty())
        new PipelineDefinition('1', new AutonomyLimits(1), [
            programStage('build', []),
            programStage('review', [revise])
        ], null, [
            new ExecutorDeclaration('acme', ExecutorDeclaration.Type.PROGRAM, [link.toString()], [:], [], [])
        ])
    }

    private static StageDefinition programStage(String name, List<TransitionRule> rules) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.PROGRAM, '', [:], Sandbox.none(), 'acme'),
        'instructions.md', [], new AutonomyLimits(1), AdvancementMode.AUTO, false, null, rules, Optional.empty())
    }
}
