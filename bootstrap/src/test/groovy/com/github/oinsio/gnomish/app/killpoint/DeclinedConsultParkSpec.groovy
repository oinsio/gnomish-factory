package com.github.oinsio.gnomish.app.killpoint

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.adapter.tracker.inmemory.CorrespondenceEntry
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.RecordedConsult
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.testfixtures.standin.StandIn
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The built-in arbiter declines (FR4, FR6, UX2 of add-decision-arbiter; design D18 as amended), on the
 * real path: the real take routes drive the real engine on the host over a real clone and a bare
 * origin, the gnome (the fake agent CLI) asks {@code Refactor or patch?} on its first round, and the
 * stage's arbiter — the same binary under the decisions block's model, through the real Claude dialect
 * and the real consult — replies with the {@code arbiter-decline} scenario: {@code outcome}
 * {@code cannot_decide}, its analysis in {@code rationale}, and the {@code chosen} ({@code patch}) and
 * {@code ranking} the flat schema makes it fill. The task parks for a human with the question and the
 * analysis, one consult spent, and no decision recorded; the option the declining named travels
 * nowhere.
 */
class DeclinedConsultParkSpec extends Specification implements TakeKillPointWorlds {

    @TempDir
    Path tempDir

    /** The analysis {@code arbiter-decline} writes in its {@code rationale}. */
    static final String ANALYSIS = 'The rules name no preference between the two approaches; no rule settles this question.'

    /** The option {@code arbiter-decline}'s declining names in its {@code chosen}, and ranks first. */
    static final String NAMED = 'patch'

    private static final PipelineDefinition ARBITERED = new PipelineDefinition('1', new AutonomyLimits(3), [
        new StageDefinition('build', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
        'instructions.md', [], new AutonomyLimits(3), AdvancementMode.AUTO, false,
        new DecisionsSection(new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'arbiter-model', [:]), 'rules.md', 3,
        DecisionScope.TASK))
    ])

    TakeKillPointWorld world

    def setup() {
        Path argv = tempDir.resolve('decision-then-plain.log')
        def link = StandIn.link(tempDir.resolve('decision-then-plain'), 'agent-arbiter-declining')
        def binary = new FactoryProperties('factory-01', link.toString(), null, null)
        world = takeHostWorld(tempDir.resolve('world'), ARBITERED, [], binary, argv, ['rules.md': 'Rule 1: name files in lower case.\n'])
        world.routes.route.call(world.takeOrder())
    }

    // Scenario: pipeline/decision-arbiter / A built-in arbiter that declines parks with its analysis
    def "D18, UX2: a built-in arbiter that declines parks the task with the question and its analysis, one consult spent"() {
        expect: 'the gnome asked once and the arbiter was consulted once; no round ran after it'
        world.agentRounds() == 2

        and: 'the consult was cannot-decide with the analysis as its reason, and it spent one of the cap'
        def consult = (world.tipState().attempts().last().stop() as Stop.DecisionNeeded).consult()
        consult.outcome() instanceof RecordedConsult.CannotDecide
        (consult.outcome() as RecordedConsult.CannotDecide).reason().raw() == ANALYSIS
        world.tipState().consultsUsed() == 1

        and: 'the park names the question, the case, and the analysis fenced as the arbiter\'s output'
        def park = onePark()
        park.contains('The gnome asked:\n')
        park.contains('Refactor or patch?')
        park.contains('was consulted and could not decide. Its analysis:\nUntrusted machine output:\n~~~~\n' + ANALYSIS + '\n~~~~\n')

        and: 'no decision was recorded'
        TaskJsonMapper.fromDto(world.tipTask()).context().decisions().isEmpty()
        !park.contains('Decisions:')
    }

    // Scenario: pipeline/decision-arbiter / A declining that names an option decides nothing
    def "D18: a declining that also names an option records no decision and reports none"() {
        expect: 'no decision record, and no advisory note announcing one'
        TaskJsonMapper.fromDto(world.tipTask()).context().decisions().isEmpty()
        world.trackerHarness.thread(world.ref).every {
            it.kind() != CorrespondenceEntry.Kind.NOTE
        }

        and: 'the recorded consult carries the analysis alone, not the option the declining named'
        def consult = (world.tipState().attempts().last().stop() as Stop.DecisionNeeded).consult()
        !(consult.outcome() as RecordedConsult.CannotDecide).reason().contains(NAMED)

        and: 'the park lists the option only among the gnome\'s options: the arbiter\'s part names none'
        def park = onePark()
        def arbiterPart = park.substring(park.indexOf('was consulted and could not decide'))
        !arbiterPart.contains(NAMED)
        !park.contains('Decisions:')
        !park.contains(' chose')
    }

    private String onePark() {
        def parks = world.trackerHarness.thread(world.ref).findAll {
            it.kind() == CorrespondenceEntry.Kind.PARK
        }
        assert parks.size() == 1
        parks.first().text()
    }
}
