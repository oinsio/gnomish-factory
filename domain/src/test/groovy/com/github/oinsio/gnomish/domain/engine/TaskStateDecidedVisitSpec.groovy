package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import java.time.Instant
import spock.lang.Specification

/**
 * The query "a decision opened this visit and no round ran" of {@link TaskState} (design D4 of
 * model-task-run-aggregate): the one question the advisory note's re-drive asks of the state. It
 * reads the opening from the visit record alone; a visit a bare return opened, and a state that
 * records no visit, answer {@code false} whatever the task's decisions are.
 *
 * <p>Implements FR3 of model-task-run-aggregate (task 5.2).
 */
class TaskStateDecidedVisitSpec extends Specification {

    static AttemptRecord round(int n) {
        AttemptRecords.of(n, AttemptRecord.Result.QUALITY_FAILURE, Instant.EPOCH, [], ExecutorUsage.none(), [], Stop.none())
    }

    static TaskState withRound(TaskState state) {
        state.recordUnburnedRound(round(0), ExecutorVersions.none())
    }

    static TaskState inVisit(StageVisit visit, List<AttemptRecord> rounds) {
        new TaskState(new Position.AtStage('build'), visit, 0, rounds, UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
    }

    // D4, FR3: the opening and the rounds of the current visit decide it; nothing else is read
    def "a decision opened this visit and no round ran: #label"() {
        expect:
        state.decisionOpenedVisitWithNoRound() == owed

        where:
        label | state || owed
        'a decision opened it, no round since' | withRound(StartStates.at('build')).decided() || true
        'a decision opened it, a round ran since' | withRound(withRound(StartStates.at('build')).decided()) || false
        'a bare return opened it' | withRound(StartStates.at('build')).resumed() || false
        'the start opened it' | StartStates.at('build') || false
        'no visit recorded, no round' | StartStates.inFirstVisit(new Position.AtStage('build'), 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 1) || false
        'decided, only a round of an earlier visit' | inVisit(new StageVisit(3, VisitOpening.DECIDED), [round(0).inVisit(2)]) || true
        'decided, a round of this visit' | inVisit(new StageVisit(3, VisitOpening.DECIDED), [round(0).inVisit(3)]) || false
    }
}
