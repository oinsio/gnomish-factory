package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.runner.AgentCheckBinding
import com.github.oinsio.gnomish.adapter.agent.runner.FakeDialect
import com.github.oinsio.gnomish.adapter.law.PipelineLaw
import com.github.oinsio.gnomish.app.describe.ProgramBounds
import com.github.oinsio.gnomish.app.port.check.FreshBoxSource
import com.github.oinsio.gnomish.app.workspace.fake.AttemptCommitWorkspaces
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.DescribedExecutors
import com.github.oinsio.gnomish.domain.engine.Engine
import com.github.oinsio.gnomish.domain.engine.EnginePorts
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.PendingBounds
import com.github.oinsio.gnomish.domain.engine.RecordedConsult
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.CheckRouting
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedCheckRounds
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.AttemptDelivery
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskProbe
import com.github.oinsio.gnomish.domain.engine.port.VerifyChainEnd
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.sandbox.environment.FakeProcess
import java.time.Duration

/**
 * NFR-R2, FR12 of add-decision-arbiter (design D12, D14): a consult that could not be consulted parks
 * the task for a human, end to end — the real engine routes a round that asks through the real {@link
 * ConsultRound}, issued through the run's retry owner over the fake agent. A consult whose every try
 * failed on its environment parks with a report counting the tries; one that failed outside the
 * environment is issued once and parks. Either way no stage attempt is burned and no consult of the
 * stage's budget is spent.
 */
class ConsultFailureParkSpec extends ConsultRoundSpecBase {

    final ScriptedExecutor gnome = new ScriptedExecutor()
    final InMemoryAttemptPersistence persistence = new InMemoryAttemptPersistence()

    /** One task run: a gnome round that asks, routed by the real engine to a consult in {@code boxes}. */
    private TaskOutcome run(FreshBoxSource boxes) {
        gnome.scripted << ExecutionResult.decisionNeeded(REQUEST.question(), REQUEST.options().gnome(), ExecutorUsage.none(),
                new ToolTrace(new AttemptKey(CONTEXT.taskId(), 'plan', 0), []), [])
        def dialect = new FakeDialect()
        def arbiter = consults(AgentCheckBinding.inFreshBoxes(runners(dialect), boxes), dialect,
                PipelineLaw.ofContent(['rules.md': RULES]))
        def ports = new EnginePorts(CheckRouting.of(gnome, new ScriptedCheckRounds(), new ScriptedCheckRounds(), new ScriptedCheckRounds()),
                new RecordingEventListener(), persistence, VirtualTimeEquipment.create(), AttemptDelivery.assumedDelivered(),
                DescribedExecutors.none(), RoundIdentity.inPlace(), PendingBounds.DEFAULTS, VerifyChainEnd.unscoped(),
                RuntimeDiskProbe.noRuntime(), arbiter)
        def stage = round(AttemptCommitWorkspaces.at('a' * 40)).stage()
        new Engine().run(new PipelineDefinition('1', new AutonomyLimits(1), [stage]), CONTEXT, StartStates.at('plan'),
        AttemptCommitWorkspaces.at('a' * 40), ports)
    }

    /** The one consult of the "cannot consult" report a parked {@code outcome} carries. */
    private static RecordedConsult.CannotConsult cannotConsult(TaskOutcome outcome) {
        def report = (outcome as TaskOutcome.Escalated).report() as EscalationReport.DecisionNeeded
        assert report.question() == REQUEST.question()
        assert report.capReached() == null
        assert report.consults().size() == 1
        report.consults()[0].outcome() as RecordedConsult.CannotConsult
    }

    // Scenario: pipeline/decision-arbiter / Persistent consult failure falls back to human
    def "NFR-R2: a consult whose three tries fail on their environment parks naming the consult, the reason and three tries"() {
        when:
        def outcome = run(failingFirst(3))

        then: 'the consult was tried three times and reached no agent'
        asked.size() == 3
        agentLaunches.isEmpty()

        and: 'the task parks for a human with the failed consult, its reason and the tries named'
        cannotConsult(outcome).reason().forLog().contains('environment: after 3 tries: ')

        and: 'not a quality failure: no attempt burned, no consult counted, the asking round recorded'
        outcome.finalState().attemptsUsed() == 0
        outcome.finalState().consultsUsed() == 0
        persistence.entries.size() == 1
    }

    // Scenario: pipeline/decision-arbiter / A consult failure outside the environment is not retried
    def "NFR-R2: a consult that ends with the reason #reason is issued once and parks, the attempt counter unchanged"() {
        given: 'the startup-read bound short, so a CLI that never writes is killed by it at once'
        agentProcess = process
        bounds = new ProgramBounds(Duration.ofMillis(350), Duration.ofHours(1), Duration.ofHours(2))

        when:
        def outcome = run(failingFirst(0))

        then: 'one box, one agent launch'
        asked.size() == 1
        agentLaunches.size() == 1

        and: 'the task parks for a human with the cannot-consult report naming the reason'
        cannotConsult(outcome).reason().forLog().startsWith(reason + ': ')

        and: 'the attempt counter and the consult budget are unchanged'
        outcome.finalState().attemptsUsed() == 0
        outcome.finalState().consultsUsed() == 0

        where:
        reason | process
        'no-result' | exited('hello m s\n')
        'deadline' | FakeProcess.running()
    }

    def cleanup() {
        Thread.interrupted()
    }
}
