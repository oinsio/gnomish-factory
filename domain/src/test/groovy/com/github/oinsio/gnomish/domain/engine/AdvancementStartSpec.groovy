package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import spock.lang.Specification

/**
 * {@code Advancement.start} — the single owner of the start position (design D5 of
 * model-task-run-aggregate): the pipeline's first stage, or the stage a manual run names — and
 * {@link TaskState#atStart}, the start state built from it, in visit 1 opened by the start. The
 * scenarios that drive {@code take} and {@code run} through it live in {@code :application}'s
 * {@code TaskStartPositionSpec}.
 *
 * <p>Implements FR8 of model-task-run-aggregate (task 6.1).
 */
class AdvancementStartSpec extends Specification {

    static final def DEFINITION = AdvancementSpec.pipeline(*['plan', 'build', 'ship'].collect {
        AdvancementSpec.stage(it, AdvancementMode.AUTO, [])
    })

    // FR8: with no stage named, a task starts at the pipeline's first declared stage
    def "the start position is the pipeline's first stage"() {
        expect:
        Advancement.start(DEFINITION) == new Position.AtStage('plan')
    }

    // FR8: a manual run that names a stage starts at that stage, wherever it sits in the order
    def "the start position of a run naming #named is that stage"() {
        expect:
        Advancement.start(DEFINITION, named) == new Position.AtStage(named)

        where:
        named << ['plan', 'build', 'ship']
    }

    // FR8: a name the pipeline does not declare is refused, never turned into a position
    def "a run naming a stage the pipeline does not declare is refused"() {
        when:
        Advancement.start(DEFINITION, 'deploy')

        then:
        def refused = thrown(IllegalArgumentException)
        refused.message == "the pipeline declares no stage named 'deploy'"
    }

    // FR8, row 1, D1: the start state stands at the owner's start position, in visit 1, nothing recorded
    def "the start state of #shape stands at #stage in visit 1 with nothing burned or recorded"() {
        when:
        TaskState started = build()

        then:
        started.position() == new Position.AtStage(stage)
        started.visit() == StageVisit.first()
        started.attemptsUsed() == 0
        started.attempts().isEmpty()
        started.totals() == UsageSnapshot.EMPTY
        started.executorVersions() == ExecutorVersions.none()
        started.pendingPolls().isEmpty()
        started.consultsUsed() == 0

        where:
        shape | stage | build
        'a task' | 'plan' | { TaskState.atStart(DEFINITION) }
        'a run naming a stage' | 'build' | {
            TaskState.atStart(DEFINITION, 'build')
        }
    }

    // FR8: the start state of a run naming an undeclared stage is refused by the owner
    def "the start state of a run naming an undeclared stage is refused"() {
        when:
        TaskState.atStart(DEFINITION, 'deploy')

        then:
        thrown(IllegalArgumentException)
    }
}
