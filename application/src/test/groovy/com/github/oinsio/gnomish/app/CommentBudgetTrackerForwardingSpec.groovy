package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.tracker.ClaimFacts
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult
import com.github.oinsio.gnomish.app.port.tracker.HumanReply
import com.github.oinsio.gnomish.app.port.tracker.OpenTask
import com.github.oinsio.gnomish.app.port.tracker.ReadyTask
import com.github.oinsio.gnomish.app.port.tracker.RemoveStaleClaimResult
import com.github.oinsio.gnomish.app.port.tracker.RepairIndexResult
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerFacts
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import java.time.Instant
import spock.lang.Specification

/**
 * NFR-R3, design D16 of add-decision-arbiter: the comment budget backstop forwards every operation
 * of the tracker port that carries no text the factory composes, its arguments and its answer
 * unchanged.
 */
class CommentBudgetTrackerForwardingSpec extends Specification {

    private static final TaskRef REF = new TaskRef('PROJ-9')

    def delegate = Mock(Tracker)
    def tracker = new CommentBudgetTracker(delegate)

    def "the operations that carry no composed text are forwarded as they are"() {
        given:
        def ready = new ArrayList<ReadyTask>()
        def task = TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Working('inst'))
        def replies = [
            new HumanReply('r', Instant.EPOCH)
        ]
        def claimed = new ClaimResult.Held('other')
        def open = new ArrayList<OpenTask>()
        def facts = new ClaimFacts.None()
        TrackerFacts trackerFacts = null
        def removed = new RemoveStaleClaimResult.Removed()
        def repaired = new RepairIndexResult.Unchanged(null)

        when:
        def results = [
            tracker.listReady(3),
            tracker.fetchTask(REF),
            tracker.collectDecisions(REF),
            tracker.claim(REF, 'inst'),
            tracker.listOpen(),
            tracker.removeStaleClaim(REF, facts),
            tracker.repairIndex(REF, trackerFacts),
        ]
        tracker.release(REF)
        tracker.recordProgress(REF)

        then:
        1 * delegate.listReady(3) >> ready
        1 * delegate.fetchTask(REF) >> task
        1 * delegate.collectDecisions(REF) >> replies
        1 * delegate.claim(REF, 'inst') >> claimed
        1 * delegate.listOpen() >> open
        1 * delegate.removeStaleClaim(REF, facts) >> removed
        1 * delegate.repairIndex(REF, trackerFacts) >> repaired
        1 * delegate.release(REF)
        1 * delegate.recordProgress(REF)
        [
            ready,
            task,
            replies,
            claimed,
            open,
            removed,
            repaired
        ].withIndex().every { expected, i ->
            results[i].is(expected)
        }
    }
}
