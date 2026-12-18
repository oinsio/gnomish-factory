package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.PassPipelines
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import java.time.Instant
import spock.lang.Specification

/**
 * {@code TaskState.consultsUsed}, the stage's recorded arbiter consults the {@code maxDecisions} wall
 * reads (FR6, NFR-C1 of add-decision-arbiter; design D12): raised only by {@code recordConsultedRound}
 * in the value that records the asking round, carried by every same-stage writer and by the
 * attempt-counter reset, zeroed only when the position moves to another stage.
 */
class TaskStateConsultCountSpec extends Specification {

    static final def DEFINITION = AdvancementSpec.pipeline(
    AdvancementSpec.stage('build', AdvancementMode.MANUAL, []),
    AdvancementSpec.stage('test', AdvancementMode.AUTO, []))

    static AttemptRecord round(AttemptRecord.Result result) {
        AttemptRecords.of(0, result, Instant.EPOCH, [], ExecutorUsage.none(), [], Stop.none())
    }

    static TaskState consulted(Position position, int consults) {
        new TaskState(position, 1, [
            round(AttemptRecord.Result.QUALITY_FAILURE)
        ], UsageSnapshot.EMPTY,
        ExecutorVersions.none(), [], consults)
    }

    // NFR-C1: a stage starts with no consult, and the short form is a stage no arbiter was consulted in
    def "NFR-C1: a starting state and the short constructor carry no consult"() {
        expect:
        StartStates.at('build').consultsUsed() == 0
        new TaskState(new Position.AtStage('build'), 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none()).consultsUsed() == 0
    }

    // NFR-C1, D12: the consult is counted in the value that records its asking round, unburned
    def "NFR-C1: recordConsultedRound records the round unburned and counts the consult in the same value"() {
        given:
        def state = consulted(new Position.AtStage('build'), 1)
        def asking = round(AttemptRecord.Result.DECISION_NEEDED)

        when:
        def next = state.recordConsultedRound(asking, ExecutorVersions.none())

        then:
        next.consultsUsed() == 2
        next.attemptsUsed() == 1
        next.attempts().last() == asking
        next.position() == state.position()
        def unburned = state.recordUnburnedRound(asking, ExecutorVersions.none())
        next.totals() == unburned.totals()
        next.executorVersions() == unburned.executorVersions()
        unburned.consultsUsed() == 1
    }

    // D12: every same-stage writer carries the count; the attempt-counter reset does not refill the budget
    def "D12: #writer carries the stage's consult count"() {
        given:
        def state = consulted(position, 2)

        expect:
        transition(state).consultsUsed() == 2

        where:
        writer | position | transition
        'recordUnburnedRound' | new Position.AtStage('build') | { TaskState s ->
            s.recordUnburnedRound(round(AttemptRecord.Result.DECISION_NEEDED), ExecutorVersions.none())
        }
        'recordQualityFailure'| new Position.AtStage('build') | { TaskState s ->
            s.recordQualityFailure(round(AttemptRecord.Result.QUALITY_FAILURE), ExecutorVersions.none())
        }
        'decided' | new Position.AtStage('build') | { TaskState s ->
            s.decided()
        }
        'resumed' | new Position.AtStage('build') | { TaskState s ->
            s.resumed()
        }
        'withPendingPolls' | new Position.AtStage('build') | { TaskState s ->
            s.withPendingPolls([])
        }
        'startOfStage' | new Position.AtStage('build') | { TaskState s ->
            s.startOfStage()
        }
        'approved' | new Position.AwaitingApproval('build') | { TaskState s ->
            s.approved(DEFINITION)
        }
    }

    // D12: the reset that rides a decision commit keeps the count beside the emptied attempts
    def "D12: #transition empties the attempts and keeps the consult count in the same value"() {
        when:
        def reset = consulted(new Position.AtStage('build'), 3)."$transition"()

        then:
        reset.attemptsUsed() == 0
        reset.attempts().isEmpty()
        reset.consultsUsed() == 3

        where:
        transition << ['decided', 'resumed']
    }

    // NFR-C1: the budget is per stage — a move to another stage starts it over
    def "NFR-C1: #writer zeroes the count with the move to another stage"() {
        expect:
        transition(consulted(new Position.AtStage('build'), 2)).consultsUsed() == 0

        where:
        writer | transition
        'recordPassAndAdvance' | { TaskState s ->
            def definition = PassPipelines.auto('build', 'test')
            s.recordPassAndAdvance(round(AttemptRecord.Result.PASSED), definition.findStage('build'), definition,
                    ExecutorVersions.none())
        }
        'startOfStage' | { TaskState s ->
            new TaskState(new Position.AtStage('test'), new StageVisit(2, VisitOpening.ADVANCED), 0, [
                round(AttemptRecord.Result.PASSED).inVisit(1)
            ], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 2).startOfStage()
        }
    }

    // NFR-C1: a negative count is no count
    def "NFR-C1: a negative consult count is refused"() {
        when:
        consulted(new Position.AtStage('build'), -1)

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains('consultsUsed')
    }
}
