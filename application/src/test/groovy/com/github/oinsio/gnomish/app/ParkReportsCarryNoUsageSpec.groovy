package com.github.oinsio.gnomish.app

import static com.github.oinsio.gnomish.status.UsageMarkdownRounds.check
import static com.github.oinsio.gnomish.status.UsageMarkdownRounds.gnome
import static com.github.oinsio.gnomish.status.UsageMarkdownRounds.priced
import static com.github.oinsio.gnomish.status.UsageMarkdownRounds.round

import com.github.oinsio.gnomish.app.port.git.UsageHistoryResult
import com.github.oinsio.gnomish.app.port.git.UsageRow
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TokenUsage
import com.github.oinsio.gnomish.domain.engine.UsageFold
import com.github.oinsio.gnomish.domain.engine.fake.PassPipelines
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeRetries
import com.github.oinsio.gnomish.status.UsageMarkdownRenderer
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR11 of fix-untruthful-operator-reports (design D8): only the finish report carries usage. The
 * checkpoint report {@link TakePauseExit} posts and the escalation report {@link TakeEscalationExit}
 * posts, over a task whose recorded rounds spent priced tokens, carry no token, no cost and no time
 * of the task's usage — neither the status text's totals line nor the finish report's usage block.
 */
class ParkReportsCarryNoUsageSpec extends Specification {

    static final TaskRef REF = new TaskRef('PROJ-1')
    static final InstanceId INSTANCE = new InstanceId('gnomish', 'ab12cd')
    static final TaskContext CONTEXT =
    new TaskContext('PROJ-1', UntrustedText.tracker('Fix the widget'), UntrustedText.tracker('body'), [])

    /** One round of {@code stage}: 60 s of agent time, 12345 input tokens of opus at $4.56, one 20 s check. */
    static final AttemptRecord ROUND = round('implement', 0, 0, [
        gnome(60, priced('opus', new TokenUsage(12_345, 678, 0, 0), '4.56'))
    ], [check(20)])

    Tracker tracker = Mock()
    String posted = null

    def setup() {
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Working(INSTANCE.value()))
    }

    /** No figure or label of the task's usage, in either of the two forms a report could carry it. */
    private static void assertNoUsage(String text) {
        assert !text.readLines().any { it.startsWith('Totals: ') }
        assert !text.contains(UsageMarkdownRenderer.HEADING)
        assert !text.contains('12345') && !text.contains('12.3k') && !text.contains('678')
        assert !text.contains('tokens') && !text.contains('$') && !text.contains('cost')
        assert !text.contains('Elapsed') && !text.contains('agent time') && !text.contains('checks time')
    }

    // Scenario: tracker/tracker-take / A checkpoint report has no totals
    def "FR11: the checkpoint report lists the rounds as recorded and carries no tokens, no cost and no usage time"() {
        given: 'the gate stage passed, its round recorded, the task parked at the gate'
        def gated = PassPipelines.gated('implement')
        def state = StartStates.at('implement').recordPassAndAdvance(ROUND, PassPipelines.stageOf(gated, 'implement'),
                gated, ExecutorVersions.none())
        def read = RecordedHistoryFixtures.answering(new UsageHistoryResult.Found([new UsageRow(ROUND)], state.totals()))

        when:
        new TakePauseExit(read).finish(new TaskOutcome.Paused(state, CONTEXT, 'implement'), 'gnomish/PROJ-1',
                TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE), VirtualTimeRetries.terminalWrite())

        then:
        1 * tracker.park(REF, ParkReason.CHECKPOINT, _ as String) >> { TaskRef ref, ParkReason reason, String text ->
            posted = text
        }
        state.totals() == UsageFold.foldAll([ROUND])
        posted.readLines().containsAll([
            'Rounds:',
            '  Stage implement:'
        ])
        and: 'the round line is kept as recorded, its check duration included (design D8, amended for task 6.3)'
        posted.readLines().contains('    Round 0: passed (1 checks passed, 20000ms)')
        assertNoUsage(posted)
    }

    // Scenario: tracker/tracker-take / An escalation report has no totals
    def "FR11: the escalation report of a stage that exhausted its attempts carries no tokens, no cost and no times"() {
        given: 'the stage burned its one attempt on a recorded round'
        def state = StartStates.at('implement').recordQualityFailure(ROUND, ExecutorVersions.none())

        when:
        TakeEscalationExit.exit(new TaskOutcome.Escalated(state, CONTEXT, new EscalationReport.AttemptsExhausted(1)),
                TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE), VirtualTimeRetries.terminalWrite())

        then:
        1 * tracker.park(REF, ParkReason.ESCALATION, _ as String) >> { TaskRef ref, ParkReason reason, String text ->
            posted = text
        }
        state.totals() == UsageFold.foldAll([ROUND])
        posted.contains('Attempt limit (1) reached')
        assertNoUsage(posted)
        !(posted =~ /\d+\s*(ms|s|min|h)\b/)
    }
}
