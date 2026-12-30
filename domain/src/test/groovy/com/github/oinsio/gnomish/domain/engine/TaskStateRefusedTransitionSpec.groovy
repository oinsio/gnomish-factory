package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.SignalFindings
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.TransitionLimits
import java.time.Instant
import spock.lang.Specification

/**
 * The refusal of a transition in the task's state (rows 14 and 18 of add-signal-transitions' state
 * table; FR7): recorded with everything else held, by a decision or by the round that gave the signal,
 * kept by the writes that say nothing about it, and removed by the next round and by every transition
 * that opens a visit.
 */
class TaskStateRefusedTransitionSpec extends Specification {

    static final RefusedSignal REFUSED = new RefusedSignal(new EntryReason(new RuleRef('implement', new Signal('plan-invalid')), SignalSource.ARBITER), [])
    static final RefusedSignal BY_ROUND = new RefusedSignal(new EntryReason(REFUSED.reason().rule(), SignalSource.STAGE), SignalFindings.TWO)

    static AttemptRecord round(int visit) {
        AttemptRecords.of(0, AttemptRecord.Result.QUALITY_FAILURE, Instant.EPOCH, [], ExecutorUsage.none(), [], Stop.none()).inVisit(visit)
    }

    static TaskState held(List<AttemptRecord> rounds = [round(4)]) {
        new TaskState(new Position.AtStage('implement'), new StageVisit(4, VisitOpening.ADVANCED), 1, rounds,
                UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 2, TransitionCounts.none())
    }

    def "the refusal is recorded and everything else is held"() {
        expect:
        held().refusedTransition().isEmpty()
        held().refusing(REFUSED) == new TaskState(new Position.AtStage('implement'), new StageVisit(4, VisitOpening.ADVANCED), 1, [round(4)],
        UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 2, TransitionCounts.none(), Optional.empty(), Optional.of(REFUSED))
        held().refusing(REFUSED) != held()
    }

    // Row 14: the round and the refusal of its signal are one value, so one commit records both.
    def "FR7: a passing round whose signal a spent limit refuses is recorded with the refusal and #findings.size() findings, and nothing moves"() {
        given: 'the rule fired once already, which is its limit'
        def taken = new StageVisit(3, VisitOpening.SIGNALLED, Optional.of(BY_ROUND.reason()))
        def before = new TaskState(new Position.AtStage('implement'), new StageVisit(4, VisitOpening.ADVANCED), 1, [round(4)],
        UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 2, TransitionCounts.recorded([taken], 1), Optional.empty(), recorded)
        def signal = BY_ROUND.reason().rule().signal()
        def passing = AttemptRecords.signalling(AttemptRecords.of(1, AttemptRecord.Result.PASSED, Instant.EPOCH, [], ExecutorUsage.none(), [], Stop.none()), signal)
        def plain = SignalledPassSpecBase.stage('implement', ['plan-invalid': 'plan'])
        def law = SignalledPassSpecBase.law([
            SignalledPassSpecBase.stage('plan'),
            plain
        ], [], new TransitionLimits(1, 15))

        when:
        def after = before.recordPassAndAdvance(passing, findings, plain, law, ExecutorVersions.none())

        then:
        after.refusedTransition() == Optional.of(new RefusedSignal(BY_ROUND.reason(), findings))
        after == before.recordUnburnedRound(passing, ExecutorVersions.none()).refusing(new RefusedSignal(BY_ROUND.reason(), findings))
        after.attempts().size() == 2
        after.position() == before.position()
        after.visit() == before.visit()
        after.transitions() == before.transitions()

        where: 'an earlier refusal is replaced, never kept'
        findings | recorded
        SignalFindings.TWO | Optional.empty()
        [] | Optional.of(REFUSED)
    }

    def "the refusal survives #name"() {
        expect:
        transition(state).refusedTransition() == Optional.of(REFUSED)

        where:
        name | state | transition
        'the pending polls' | held().refusing(REFUSED) | { TaskState it ->
            it.withPendingPolls([])
        }
        'a pickup with no closed visit\'s round' | held().refusing(REFUSED) | { TaskState it ->
            it.startOfStage()
        }
        'a pickup that drops a closed visit\'s round' | held([round(3), round(4)]).refusing(REFUSED) | { TaskState it ->
            it.startOfStage()
        }
    }

    def "#name removes the refusal"() {
        expect:
        transition(held().refusing(REFUSED)).refusedTransition().isEmpty()

        where:
        name | transition
        'the next round' | { TaskState it ->
            it.recordQualityFailure(round(4), ExecutorVersions.none())
        }
        'a decision' | { TaskState it -> it.decided() }
        'a human\'s reply' | { TaskState it -> it.humanDecided() }
        'a bare return' | { TaskState it -> it.resumed() }
        'a signalled transition' | { TaskState it ->
            it.signalled(new PositionChoice.Chosen(new Position.AtStage('plan'), REFUSED.reason()), 1)
        }
    }
}
