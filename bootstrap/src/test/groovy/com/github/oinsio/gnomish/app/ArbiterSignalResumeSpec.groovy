package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.PendingRoundKills.Kill
import com.github.oinsio.gnomish.app.PendingRoundKills.Killed
import com.github.oinsio.gnomish.domain.engine.*
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.port.AttemptPersistence
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.*
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * An arbiter that chooses an option of the pipeline's law, on both media over a real origin (FR9, FR10,
 * NFR-R1, NFR-R2 of add-signal-transitions; design D8, D16, rows 17 and 18 of its state table;
 * crash-consistency items 4, 8, 12): the decision commit records the choice, the signal it gave and
 * either the move or the refusal, and an instance that dies on either side of that commit leaves a
 * record the next one continues from, with one consult, one decision and one transition in all.
 *
 * <p>The arbiter is the {@code claude} entry over the fake agent, which chooses the option {@code
 * refactor}: here that is the option of {@code build}'s rule. The law is {@code build}, {@code middle},
 * {@code revise}; the rule leads to {@link #target}, past {@code middle}, so a lost signal shows.
 */
class ArbiterSignalResumeSpec extends ProviderHoldResumeSpecBase {

    static final Signal REFACTOR = new Signal('needs-refactor')
    static final RuleRef RULE = new RuleRef('build', REFACTOR)
    static final EntryReason BY_ARBITER = new EntryReason(RULE, SignalSource.ARBITER)

    /** Where the rule leads: past {@code middle}, or back to {@code build} for a limit to stop. */
    String target = 'revise'

    def setup() {
        scenario = 'arbiter-select-first'
    }

    // Scenario: pipeline/decision-arbiter / The arbiter chooses the law's option and the task moves
    def "FR9, NFR-R1: in #mode mode, the arbiter's choice of the rule's option moves the task once, the instance dying #death"() {
        given:
        script([
            asksWithTwoOptions(),
            completedAnswer()
        ])

        when: 'an instance runs the asking round, and where it dies the next one picks the branch up'
        def outcome = instance(mode, listener, null, 'box-a', killed(death, 1))
        if (death != NEVER) {
            assert !(outcome instanceof TaskOutcome.Completed)
            assert decisions().size() == (death == AFTER_DECISION ? 1 : 0)
            outcome = instance(mode, listener, recognise(mode), 'box-b')
        }

        then: 'the task ran on at the rule\'s target and passed the stage between by'
        outcome instanceof TaskOutcome.Completed
        requests() == ['start -'] * 2
        stagesStarted() == ['build', 'revise']

        and: 'one consult, and the transition announced once with its source'
        events(EngineEvent.ArbiterConsulted).size() == 1
        events(EngineEvent.TransitionTaken)*.reason() == [BY_ARBITER]
        events(EngineEvent.TransitionRefused).isEmpty()

        and: 'the branch records one decision, naming the options by their origin and the signal it gave'
        decisions().size() == 1
        with(decisions().first()) {
            body().startsWith('refactor')
            signal() == Optional.of(REFACTOR)
            answers().options() == OFFERED
        }
        stateAt(REGISTER).transitions().ofRule(RULE) == 1
        originTip() == tip()

        and:
        secondPassIsNoOp(mode)

        where:
        [mode, death] << [
            ['host', 'container'],
            [
                NEVER,
                AFTER_ROUND,
                AFTER_DECISION
            ]
        ].combinations()
    }

    // Scenario: git/git-task-persistence / A pickup after the decision's commit parks without a second consult
    // Scenario: pipeline/decision-arbiter / The arbiter's signal at a spent limit records the decision and parks
    def "FR9, FR10, NFR-R2: in #mode mode, the arbiter's signal at a spent limit is recorded with its decision and raised again at every pickup, the instance dying #death"() {
        given: 'a rule back to its own stage, taken once and refused the second time'
        target = 'build'
        script([asksWithTwoOptions()] * 2)

        when: 'an instance whose park is lost, as a kill before the park leaves the branch'
        def outcome = instance(mode, listener, null, 'box-a', killed(death, 2))
        if (death != NEVER) {
            assert decisions().size() == 1
            outcome = instance(mode, listener, recognise(mode), 'box-b')
        }

        then: 'the stop names the rule, its limit and the one transition taken'
        def stop = new EscalationReport.TransitionStopped(RULE, EscalationReport.TransitionStopped.Reason.RULE_LIMIT, 1, [
            new StageVisit(2, VisitOpening.SIGNALLED, Optional.of(BY_ARBITER), OptionalInt.of(1))
        ])
        stopped(outcome) == stop
        events(EngineEvent.TransitionTaken).size() == 1
        events(EngineEvent.TransitionRefused)*.source() == [SignalSource.ARBITER]
        events(EngineEvent.ArbiterConsulted).size() == 2

        and: 'the refused choice is a recorded decision, and the position is held'
        decisions()*.signal() == [
            Optional.of(REFACTOR),
            Optional.of(REFACTOR)
        ]
        def recorded = stateAt(REGISTER)
        recorded.position() == new Position.AtStage('build')
        recorded.transitions().task() == 1
        recorded.refusedTransition() == Optional.of(new RefusedSignal(BY_ARBITER, []))

        and: 'the visit names the decision whose signal was taken, not the refused one'
        recorded.visit() == new StageVisit(2, VisitOpening.SIGNALLED, Optional.of(BY_ARBITER), OptionalInt.of(1))

        when: 'two more pickups, each of which loses its park too'
        def before = durable()
        def announced = listener.events.size()
        def again = ['box-c', 'box-d'].collect {
            stopped(instance(mode, listener, recognise(mode), it))
        }

        then: 'each raises the same stop; nothing ran, was consulted, was written or was announced'
        again == [stop] * 2
        durable() == before
        listener.events.drop(announced).every {
            it instanceof EngineEvent.RunStarted || it instanceof EngineEvent.TaskFinished
        }

        where:
        [mode, death] << [
            ['host', 'container'],
            [NEVER, AFTER_ROUND]
        ].combinations()
    }

    static final String NEVER = 'nowhere'
    static final String AFTER_ROUND = 'after the round commit'
    static final String AFTER_DECISION = 'after the decision commit'

    static final ConsultOptions OFFERED = new ConsultOptions([
        UntrustedText.branchDocument('patch'),
        UntrustedText.branchDocument('keep')
    ], [
        new ConsultOption.Law(UntrustedText.branchDocument('refactor'), REFACTOR)
    ])

    /** Every event of every instance of the feature, in order. */
    final RecordingEventListener listener = new RecordingEventListener()

    private <T extends EngineEvent> List<T> events(Class<T> kind) {
        listener.events.findAll {
            kind.isInstance(it)
        } as List<T>
    }

    /** The stages whose rounds were started, each once: an instance that died at a start is not counted twice. */
    private List<String> stagesStarted() {
        events(EngineEvent.AttemptStarted)*.key()*.stage().unique()
    }

    private static EscalationReport stopped(TaskOutcome outcome) {
        assert outcome instanceof TaskOutcome.Escalated
        outcome.report()
    }

    /** The gnome's question with two options of its own, neither of which the arbiter chooses. */
    private String asksWithTwoOptions() {
        asking().replace('patch', 'keep').replace('refactor', 'patch')
    }

    /** The kill of the {@code n}-th asking round's window, one step after its commit or one after its decision's. */
    private static Kill killed(String death, int n) {
        int persisted = 0
        int started = 0
        def dying = death == AFTER_ROUND
        new Kill(
                persistence: { AttemptPersistence persistence ->
                    [persistPending: { String taskId, TaskState state ->
                            persistence.persistPending(taskId, state)
                        },
                        persist: { String taskId, TaskState state, ToolTrace trace ->
                            persistence.persist(taskId, state, trace)
                            if (dying && ++persisted == n) {
                                throw new Killed()
                            }
                        }] as AttemptPersistence
                },
                port: { StageExecutor port ->
                    [execute: { StageExecutor.Request request ->
                            if (death == AFTER_DECISION && ++started> n) {
                                throw new Killed()
                            }
                            port.execute(request)
                        },
                        poll: { StageExecutor.Request request, turn ->
                            port.poll(request, turn)
                        },
                        answersFromRecord: { StageExecutor.Request request ->
                            port.answersFromRecord(request)
                        }] as StageExecutor
                })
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

    private List<Decision> decisions() {
        contextAt(REGISTER).decisions()
    }

    @Override
    protected PipelineDefinition pipeline() {
        def rule = new TransitionRule(REFACTOR, target, [SignalSource.ARBITER] as Set, OptionalInt.of(1), Optional.of('refactor'))
        new PipelineDefinition('1', new AutonomyLimits(1), [
            stage('build', decisions, [rule]),
            stage('middle', null, []),
            stage('revise', null, [])
        ], null, [
            new ExecutorDeclaration('acme', ExecutorDeclaration.Type.PROGRAM, [link.toString()], [:], [], [])
        ])
    }

    private static StageDefinition stage(String name, DecisionsSection decisions, List<TransitionRule> rules) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.PROGRAM, '', [:], Sandbox.none(), 'acme'),
        'instructions.md', [], new AutonomyLimits(1), AdvancementMode.AUTO, false, decisions, rules, Optional.empty())
    }
}
