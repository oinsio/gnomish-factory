package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.SignalledVisits
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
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

    static TaskState signalled(SignalSource source, List<AttemptRecord> rounds) {
        inVisit(SignalledVisits.opened(3, new RuleRef('build', new Signal('again')), source), rounds)
    }

    // The run state of the same visits (FR15 of model-task-run-aggregate)
    def "a run with no outcome and no round is #expected.simpleName when #source gave the signal that opened the visit"() {
        expect:
        new TaskRun(new TaskContext('T-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), []), signalled(source, []), null, null, false)
        .runState().class == expected

        where:
        source | expected
        SignalSource.ARBITER | RunState.Answered
        SignalSource.HUMAN | RunState.Answered
        SignalSource.STAGE | RunState.Created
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
        'the arbiter\'s signal opened it, no round since' | signalled(SignalSource.ARBITER, []) || true
        'a human\'s signal opened it, no round since' | signalled(SignalSource.HUMAN, []) || true
        'a round\'s own signal opened it' | signalled(SignalSource.STAGE, []) || false
        'the arbiter\'s signal opened it, a round ran since' | signalled(SignalSource.ARBITER, [round(0).inVisit(3)]) || false
        'a bare return after the arbiter\'s signal, which keeps the reason' | signalled(SignalSource.ARBITER, []).resumed() || false
        'a bare return after a human\'s signal, which keeps the reason' | signalled(SignalSource.HUMAN, []).resumed() || false
        'a decision after a round\'s own signal, which keeps the reason' | signalled(SignalSource.STAGE, []).decided() || true
        'decided, a round of this visit' | inVisit(new StageVisit(3, VisitOpening.DECIDED), [round(0).inVisit(3)]) || false
    }
}
