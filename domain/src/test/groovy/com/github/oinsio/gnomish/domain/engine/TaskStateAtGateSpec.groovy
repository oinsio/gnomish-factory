package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import spock.lang.Specification

/**
 * {@code TaskState.atGate()}: the one query of "the task waits at a gate", over every position.
 *
 * <p>Implements FR15 of model-task-run-aggregate.
 */
class TaskStateAtGateSpec extends Specification {

    static final Map<Position, Boolean> GATE_BY_POSITION = [
        (new Position.AtStage('build')): false,
        (new Position.AwaitingApproval('build')): true,
        (new Position.PipelineEnd()): false
    ]

    // FR15 of model-task-run-aggregate
    def "a state is at a gate only while it awaits an approval: #position"() {
        expect:
        StartStates.inFirstVisit(position, 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none()).atGate() == gate

        where:
        position << GATE_BY_POSITION.keySet()
        gate = GATE_BY_POSITION[position]
    }

    def "the table above holds every kind of position"() {
        expect:
        GATE_BY_POSITION.keySet()*.class as Set == Position.permittedSubclasses as Set
    }
}
