package com.github.oinsio.gnomish.app.killpoint

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.adapter.tracker.inmemory.CorrespondenceEntry
import com.github.oinsio.gnomish.app.TakeOrder
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerUnavailableException
import com.github.oinsio.gnomish.app.take.TrackerAdvisoryNote
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.testfixtures.standin.StandIn
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * Flow spec of design D15 of add-decision-arbiter, the single-owner row "The engine's outcome"
 * ({@code testing.md}, "Invariant specs across a flow"): a decision an arbiter makes inside a run is
 * in that run's own finish report. The real take routes drive the real engine on the host, over a
 * real clone and a bare origin: the gnome (the fake agent) asks on its first round, the stage's
 * arbiter — the same binary under the decisions block's model — chooses an option through the real
 * consult, the decision is committed to the branch, the next round completes, and the run's finish
 * is published to the in-memory tracker. The task starts with no decision, so a finish report built
 * from the run's starting context would list none.
 *
 * <p>The second feature is the same flow with the advisory note refused by the tracker and a stage
 * whose check never passes: the refusal is one warning, the work goes on, and the escalation park
 * the run ends in lists the decision the note could not announce (D9 as amended 2026-12-07, task
 * 6.3).
 *
 * <p>FR8, FR9 of add-decision-arbiter.
 */
class DecisionInRunReportSpec extends Specification implements TakeKillPointWorlds {

    @TempDir
    Path tempDir

    private static final String RULES = 'Rule 1: prefer the refactor.\n'

    /** One stage whose gnome may ask, decided by the stage's arbiter under {@code rules.md}. */
    private static final PipelineDefinition ARBITERED = new PipelineDefinition('1', new AutonomyLimits(3), [
        new StageDefinition('build', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
        'instructions.md', [], new AutonomyLimits(3), AdvancementMode.AUTO, false,
        new DecisionsSection(new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'arbiter-model', [:]), 'rules.md', 3,
        DecisionScope.TASK))
    ])

    /**
     * The stage of {@link #ARBITERED} whose check asks for a file no round writes, so the run spends
     * its attempts after the decision and parks for a human (AttemptsExhausted).
     */
    private static final PipelineDefinition ARBITERED_NEVER_PASSING = new PipelineDefinition('1', new AutonomyLimits(2), [
        new StageDefinition('build', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
        'instructions.md', [
            VerifyChecks.builtin('files_exist', [files: ['never-written.txt']])
        ], new AutonomyLimits(2),
        AdvancementMode.AUTO, false,
        new DecisionsSection(new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'arbiter-model', [:]), 'rules.md', 3,
        DecisionScope.TASK))
    ])

    /** The world's tracker, except that every advisory note is refused, as an outage would refuse it. */
    static final class NoteRefusingTracker implements Tracker {
        @Delegate
        final Tracker inner

        NoteRefusingTracker(Tracker inner) {
            this.inner = inner
        }

        @Override
        void postNote(TaskRef ref, String text) {
            throw new TrackerUnavailableException('notes are refused')
        }
    }

    // Scenario: pipeline/decision-arbiter / A refused note does not stop the work
    def "FR8, D9: a refused advisory note is one GF203 warning, the work goes on, and the park lists the decision"() {
        given: 'the arbitered task whose check never passes, run through a tracker that refuses every note'
        Path argv = tempDir.resolve('decision-then-plain.log')
        def link = StandIn.link(tempDir.resolve('decision-then-plain'), 'agent-arbitered')
        def binary = new FactoryProperties('factory-01', link.toString(), null, null)
        def world = takeHostWorld(tempDir.resolve('world'), ARBITERED_NEVER_PASSING, [], binary, argv, ['rules.md': RULES])
        def order = world.takeOrder()
        def refusing = new TakeOrder(order.run(), order.trackerTask(), new NoteRefusingTracker(world.tracker), order.instanceId())

        when: 'the take runs the task to its end'
        def warnings = LogCaptureSupport.capture(TrackerAdvisoryNote, Level.WARN) {
            world.routes.route.call(refusing)
        }

        then: 'one warning names the task and the decision\'s number'
        warnings.size() == 1
        warnings[0].formattedMessage.startsWith(OperatorEvent.ADVISORY_NOTE_NOT_POSTED.head())
        warnings[0].formattedMessage.contains("task ${world.taskId}'s decision #1 was not posted")

        and: 'the next round started: the gnome ran again after the consult'
        world.agentRounds() >= 3

        and: 'no note reached the tracker, and the park the run ended in lists the decision'
        def thread = world.trackerHarness.thread(world.ref)
        thread.every { it.kind() != CorrespondenceEntry.Kind.NOTE }
        def parks = thread.findAll {
            it.kind() == CorrespondenceEntry.Kind.PARK
        }
        parks.size() == 1
        def park = parks.first().text()
        park.contains('Decisions:\n  - #1 (by ')
        park.contains('refactor')
        park.indexOf('Attempt limit') <park.indexOf('Decisions:')
    }

    // Scenario: pipeline/decision-arbiter / A decision made in a run is in that run's report
    def "FR8, D15: the arbiter's decision made during a run is listed in that run's finish report"() {
        given: 'a task with no decision, its gnome asking once and then completing, its arbiter choosing the first option'
        Path argv = tempDir.resolve('decision-then-plain.log')
        def link = StandIn.link(tempDir.resolve('decision-then-plain'), 'agent-arbitered')
        def binary = new FactoryProperties('factory-01', link.toString(), null, null)
        def world = takeHostWorld(tempDir.resolve('world'), ARBITERED, [], binary, argv, ['rules.md': RULES])
        assert TaskJsonMapper.fromDto(world.tipTask()).context().decisions().isEmpty()

        when: 'the take runs the task to its end'
        world.routes.route.call(world.takeOrder())

        then: 'the arbiter was consulted once, under its own model'
        world.agentRounds() == 3

        and: 'the finish report published for that run lists the decision: the chosen option and its rationale'
        def finishes = world.trackerHarness.thread(world.ref).findAll {
            it.kind() == CorrespondenceEntry.Kind.FINISH
        }
        finishes.size() == 1
        def report = finishes.first().text()
        report.contains('Decisions')
        report.contains('refactor')
        report.contains('rule 1 covers it')
    }
}
