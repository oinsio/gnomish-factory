package com.github.oinsio.gnomish.serveobservability

import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.app.take.TaskSummaryAssembler
import com.github.oinsio.gnomish.domain.engine.EngineEvent
import com.github.oinsio.gnomish.domain.engine.ExecutorRole
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TokenUsage
import com.github.oinsio.gnomish.domain.engine.UsageCost
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.status.PickupHolder
import java.time.Instant
import spock.lang.Specification

/**
 * {@link TaskOutcomeLineAssembler}'s figures by scope (design D1, D4, D5 of
 * fix-untruthful-operator-reports): the pickup's rounds and tokens are the summary's pickup usage —
 * what the task's totals hold beyond the totals the pickup's first engine run started from — and
 * the task's are its totals at the result; the line of a crashed slot claims nothing. The holder is
 * fed the engine's own run-start event, as the slot's engine feeds it.
 *
 * <p>FR5, FR6, FR16 of fix-untruthful-operator-reports.
 */
class TaskOutcomeLineScopesSpec extends Specification {

    private static final InstanceInfo INSTANCE = new InstanceInfo('gnomish-x7k2q1', 'worker-1', '0.1.0')
    private static final String TASK_ID = 'PROJ-1'
    private static final Instant STARTED_AT = Instant.parse('2026-08-03T10:00:00Z')
    private static final Instant FINISHED_AT = Instant.parse('2026-08-03T10:05:30Z')
    private static final TokenUsage EARLIER = new TokenUsage(100L, 10L, 0L, 0L)
    private static final TokenUsage THIS_PICKUP = new TokenUsage(30L, 3L, 1L, 2L)

    private final PickupHolder pickups = new PickupHolder()
    private final TaskSummaryAssembler summaries = new TaskSummaryAssembler(pickups)

    private static UsageSnapshot totals(int rounds, Map<String, TokenUsage> tokens) {
        new UsageSnapshot([(ExecutorRole.TRANSFORM): tokens], UsageCost.NONE, rounds, null)
    }

    /** The task held two rounds of {@code EARLIER} when the pickup's engine started, and five at the result. */
    private TaskState pickupOfThreeRounds() {
        pickups.pickupStarted(TASK_ID)
        pickups.onEvent(new EngineEvent.RunStarted(TASK_ID, new Position.AtStage('build'), 0, totals(2, ['m': EARLIER])))
        StartStates.inFirstVisit(new Position.AtStage('review'), 1, [], totals(5, [
            'm': new TokenUsage(130L, 13L, 1L, 2L),
            'n': THIS_PICKUP
        ]), ExecutorVersions.none())
    }

    // FR5, FR6, D2: the pickup's figures are the difference from its baseline, the task's are the totals
    def "FR6: a #kind line carries the pickup's three rounds and their tokens apart from the task's five"() {
        given:
        def result = resultOf(pickupOfThreeRounds())

        when:
        def line = TaskOutcomeLineAssembler.assemble(summaries, INSTANCE, TASK_ID, result, STARTED_AT, FINISHED_AT)

        then:
        line.stageAttempts() == 1
        line.pickupRounds() == 3
        line.pickupTokensByModel() == ['m': new LedgerTokenUsage(30L, 3L, 1L, 2L), 'n': new LedgerTokenUsage(30L, 3L, 1L, 2L)]
        line.taskRounds() == 5
        line.taskTokensByModel() == ['m': new LedgerTokenUsage(130L, 13L, 1L, 2L), 'n': new LedgerTokenUsage(30L, 3L, 1L, 2L)]

        where:
        kind | resultOf
        'delivered' | { TaskState s ->
            new TakeResult.Delivered(s, 'shipped it')
        }
        'awaitingHuman' | { TaskState s ->
            new TakeResult.AwaitingHuman(s, ParkReason.ESCALATION, 'needs a human')
        }
    }

    // FR18 of add-sandbox-base-image, D14 of fix-untruthful-operator-reports: the crash line is the
    //     summary of a result with no state, however much the holder holds for the task
    def "FR16: a crashed slot's line is aborted with no stage, no attempts, zero rounds and no tokens, and the slot's wall time"() {
        given: 'a holder that recorded a run start of the task'
        pickupOfThreeRounds()

        when:
        def line = TaskOutcomeLineAssembler.crashed(INSTANCE, TASK_ID, STARTED_AT, FINISHED_AT)

        then:
        line == new TaskOutcomeLine(
                INSTANCE, TASK_ID, TaskOutcome.ABORTED, null, null, 0,
                STARTED_AT, FINISHED_AT, 330_000L, 0, [:], 0, [:])
    }

    def "a crashed slot's line refuses a finish before its start"() {
        when:
        TaskOutcomeLineAssembler.crashed(INSTANCE, TASK_ID, FINISHED_AT, STARTED_AT)

        then:
        thrown(IllegalArgumentException)
    }
}
