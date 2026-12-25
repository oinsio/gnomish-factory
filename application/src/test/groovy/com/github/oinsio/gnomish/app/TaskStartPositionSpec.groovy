package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.take.TrackerTaskSynthesizer
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import spock.lang.Specification

/**
 * A task starts at one position (FR8, design D5 of model-task-run-aggregate): {@code take}'s
 * {@link TrackerTaskSynthesizer} and {@code run}'s {@link AdHocTaskSynthesizer} both take the start
 * position from {@code Advancement}, so on one pipeline they start at the same stage in visit 1, and
 * a manual run that names a stage starts there, in visit 1.
 *
 * <p>Implements FR8 of model-task-run-aggregate (task 6.1).
 */
class TaskStartPositionSpec extends Specification {

    private static final AutonomyLimits LIMITS = new AutonomyLimits(3)

    private static StageDefinition stage(String name) {
        new StageDefinition(name, 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [], LIMITS, AdvancementMode.AUTO)
    }

    private static final PipelineDefinition PIPELINE =
    new PipelineDefinition('1', LIMITS, [
        stage('plan'),
        stage('implement'),
        stage('review')
    ])

    private static RunArguments run(String fromStage) {
        new RunArguments(Path.of('').toAbsolutePath(), new TaskSource.Inline('title'), 'manual-1', fromStage,
                RunArguments.Mode.GIT, null, null, false, null)
    }

    // Scenario: pipeline/stage-engine / A tracker task and a manual run start at the same stage
    def "FR8: a task started by take and one started by run with no stage named start at the first stage, in visit 1"() {
        given:
        def snapshot = new TaskSnapshot('PROJ-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'))

        when:
        def taken = TrackerTaskSynthesizer.synthesize(snapshot, PIPELINE).initialState()
        def ran = new AdHocTaskSynthesizer(new VirtualClock(), new Random()).synthesize(run(null), PIPELINE).initialState()

        then:
        taken.position() == new Position.AtStage('plan')
        ran.position() == taken.position()
        taken.visit() == StageVisit.first()
        ran.visit() == StageVisit.first()
        ran == taken
    }

    // Scenario: pipeline/stage-engine / A manual run that names a stage starts there
    def "FR8: a manual run that names a stage starts at that stage, in visit 1"() {
        when:
        def ran = new AdHocTaskSynthesizer(new VirtualClock(), new Random()).synthesize(run('review'), PIPELINE).initialState()

        then:
        ran.position() == new Position.AtStage('review')
        ran.visit() == StageVisit.first()
        ran.attemptsUsed() == 0
        ran.attempts().isEmpty()
    }
}
