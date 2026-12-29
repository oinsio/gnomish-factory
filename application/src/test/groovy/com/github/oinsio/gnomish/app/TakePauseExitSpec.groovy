package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.git.ParkDeliveryVerdict
import com.github.oinsio.gnomish.app.port.tracker.*
import com.github.oinsio.gnomish.app.take.ParkTransition
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeRetries
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification
/**
 * FR13, FR18, D12 of add-tracker-port and FR7 of add-claim-heartbeat: a fresh {@code Paused}
 * checkpoint parks the task as {@code AwaitingHuman(CHECKPOINT)} — but the park is git-unfenced, so
 * {@link TakePauseExit} guards it with a "claim still ours" pre-write check. When the claim was
 * reaped or taken over mid-run the checkpoint park is skipped (no overwrite of the new holder's
 * state); the run still returns the mapped result.
 */
class TakePauseExitSpec extends Specification {

    static final TaskRef REF = new TaskRef('PROJ-1')
    static final InstanceId INSTANCE = new InstanceId('gnomish', 'ab12cd')
    static final TaskContext CONTEXT = new TaskContext('PROJ-1', UntrustedText.tracker('Fix the widget'), UntrustedText.tracker('body'), List.<Decision> of())
    static final TaskState STATE = StartStates.at('verify')
    static final String BRANCH = 'gnomish/PROJ-1'

    Tracker tracker = Mock()

    // FR5, UX2 of fix-lifecycle-push: an exhausted delivery fence hands the exit a one-line note,
    // which the checkpoint report the human reads must carry — and nothing must be appended when the
    // fence reported the park delivered.
    def "the delivery fence's note is appended to the checkpoint report, and only when there is one"() {
        given:
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Working(INSTANCE.value()))
        def paused = new TaskOutcome.Paused(STATE, CONTEXT, 'build')

        when:
        def result = new TakePauseExit(RecordedHistoryFixtures.none()).finish(
                paused,
                BRANCH,
                TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE),
                VirtualTimeRetries.terminalWrite(),
                new ParkTransition.Fresh({
                    verdict
                } as ParkTransition.ParkIntent, {}))

        then:
        1 * tracker.park(REF, ParkReason.CHECKPOINT, { String report ->
            report.endsWith(expectedTail)
        })
        (result as TakeResult.AwaitingHuman).report().endsWith(expectedTail)

        where:
        verdict | expectedTail
        new ParkDeliveryVerdict.Undelivered(
                'Note: origin is behind this park — branch gnomish/PROJ-1 could not be pushed.') |
                'Note: origin is behind this park — branch gnomish/PROJ-1 could not be pushed.'
        new ParkDeliveryVerdict.Delivered() |
                'Review the work, then move the task back to ready to continue. A reply in the tracker is optional and is recorded as a decision.'
    }

    // FR10 of add-signal-transitions: a reply is read at the checkpoint, and one with a mistyped signal parks it again
    def "the checkpoint comment names the signals a human may give at the stage, before the way to continue"() {
        given:
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Working(INSTANCE.value()))

        when:
        new TakePauseExit(RecordedHistoryFixtures.none()).finish(new TaskOutcome.Paused(STATE, CONTEXT, 'build'), BRANCH,
                TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE, TransitionStoppedRenderSpec.LAW), VirtualTimeRetries.terminalWrite())

        then:
        1 * tracker.park(REF, ParkReason.CHECKPOINT, { String report ->
            report.endsWith('A reply may name one of these signals on its first line:\nSignal: again\nSignal: rework\n'
            + 'Review the work, then move the task back to ready to continue. A reply in the tracker is optional and is recorded as a decision.')
        })
    }

    // FR13, FR18, D12: the checkpoint park is written for real when the claim is still ours.
    def "finish parks CHECKPOINT with a rendered report when the claim is still ours"() {
        given:
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, new TrackerTaskState.Working(INSTANCE.value()))
        def paused = new TaskOutcome.Paused(STATE, CONTEXT, 'build')

        when:
        def result = new TakePauseExit(RecordedHistoryFixtures.none()).finish(paused, BRANCH, TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE), VirtualTimeRetries.terminalWrite())

        then:
        1 * tracker.park(REF, ParkReason.CHECKPOINT, { String report ->
            report.contains('PROJ-1') &&
            report.contains(BRANCH) &&
            report.contains(TerminalOutcomeRender.checkpointLine('build')) &&
            report.toLowerCase().contains('ready')
        })

        and:
        result instanceof TakeResult.AwaitingHuman
        def awaiting = result as TakeResult.AwaitingHuman
        awaiting.reason() == ParkReason.CHECKPOINT
        awaiting.report().contains(BRANCH)
    }

    // FR7 of add-claim-heartbeat: a claim reaped/taken over mid-run must not overwrite the new
    // holder's state — the pre-write guard skips the checkpoint park.
    def "finish skips the checkpoint park when the claim is no longer ours (#state)"() {
        given:
        tracker.fetchTask(REF) >> TrackerTaskFixtures.taskWith(REF, state)
        def paused = new TaskOutcome.Paused(STATE, CONTEXT, 'build')

        when:
        def result = new TakePauseExit(RecordedHistoryFixtures.none()).finish(paused, BRANCH, TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE), VirtualTimeRetries.terminalWrite())

        then: 'no park is written'
        0 * tracker.park(*_)

        and: 'the run still returns the mapped AwaitingHuman(CHECKPOINT) result'
        result instanceof TakeResult.AwaitingHuman
        (result as TakeResult.AwaitingHuman).reason() == ParkReason.CHECKPOINT

        where:
        state << [
            new TrackerTaskState.Working('other-instance-xyz'),
            new TrackerTaskState.Ready(),
            new TrackerTaskState.Gone(),
        ]
    }
}
