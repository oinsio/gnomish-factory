package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.domain.engine.*
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.SignalFindings
import com.github.oinsio.gnomish.domain.pipeline.*
import com.github.oinsio.gnomish.testfixtures.standin.StandIn

/**
 * The window between the commit of a round whose signal a spent limit refused and the park that
 * follows it, on both media (FR7, NFR-R2 of add-signal-transitions; design D11, row 14 of its state
 * table; crash-consistency items 2, 8, 12): the round is recorded as passed with its signal and the
 * position held, and its own commit records the refusal with the findings the signal carried. The
 * pickup reads that field, raises the same stop, starts no executor and writes no commit.
 *
 * <p>The instance returns the escalation to a caller that records no park, which is exactly what a
 * kill before the park leaves at the register. The law is one stage whose rule leads back to itself
 * with the limit 1.
 */
class RefusedTransitionResumeSpec extends PendingRoundResumeSpecBase {

    static final RuleRef AGAIN = new RuleRef('build', new Signal('needs-revision'))
    static final EntryReason BY_STAGE = new EntryReason(AGAIN, SignalSource.STAGE)

    /** What the stand-in's answer carries: the fixture's two findings, the first with no details. */
    static final List<VerdictAnswer.Result> FINDINGS = [
        new VerdictAnswer.Result(SignalFindings.BLOCKING.level(), new Finding('load may answer null', 'src/Foo.java:12', null), SignalFindings.BLOCKING.fingerprint()),
        SignalFindings.PLAIN
    ]

    def setup() {
        def signal = StandIn.data('executor-result#signal-findings').trim()
        script([signal, signal])
    }

    // Scenario: pipeline/stage-transitions / A rule's own limit overrides the default
    def "FR7, NFR-R2: in #mode mode, a refused transition whose park was lost is raised again from the record, however often it is picked up"() {
        given:
        def first = new RecordingEventListener()

        when: 'the first instance takes the rule once and is refused the second time'
        def live = instance(mode, first, null, 'box-a')

        then:
        stopped(live) == new EscalationReport.TransitionStopped(AGAIN, EscalationReport.TransitionStopped.Reason.RULE_LIMIT, 1, [
            new StageVisit(2, VisitOpening.SIGNALLED, Optional.of(BY_STAGE), OptionalInt.empty(), FINDINGS)
        ])
        count(first, EngineEvent.TransitionTaken) == 1
        count(first, EngineEvent.TransitionRefused) == 1

        and: 'the register holds the refused round, and the branch reads as a run in progress'
        def recorded = stateAt(REGISTER)
        recorded.position() == new Position.AtStage('build')
        recorded.visit().number() == 2
        recorded.transitions().task() == 1
        recorded.attempts().last().result() == AttemptRecord.Result.PASSED
        recorded.attempts().last().signal() == Optional.of(AGAIN.signal())
        recorded.refusedTransition() == Optional.of(new RefusedSignal(BY_STAGE, FINDINGS))
        new TaskRun(FakeAgentSupport.defaultTaskContext(), recorded, null, null, false).runState() == new RunState.InProgress()

        when: 'two pickups in turn, each of which loses its park too'
        def before = durable()
        def second = new RecordingEventListener()
        def outcomes = ['box-b', 'box-c'].collect {
            instance(mode, second, recognise(mode), it)
        }

        then: 'each raises the same stop, and nothing ran, was written or was announced'
        outcomes.collect { stopped(it) } == [stopped(live)] * 2
        durable() == before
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

    @Override
    protected PipelineDefinition pipeline() {
        def again = new TransitionRule(AGAIN.signal(), 'build', [SignalSource.STAGE] as Set, OptionalInt.of(1), Optional.empty())
        new PipelineDefinition('1', new AutonomyLimits(1), [
            new StageDefinition('build', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.PROGRAM, '', [:], Sandbox.none(), 'acme'),
            'instructions.md', [], new AutonomyLimits(1), AdvancementMode.AUTO, false, null, [again], Optional.empty())
        ], null, [
            new ExecutorDeclaration('acme', ExecutorDeclaration.Type.PROGRAM, [link.toString()], [:], [], [])
        ])
    }
}
