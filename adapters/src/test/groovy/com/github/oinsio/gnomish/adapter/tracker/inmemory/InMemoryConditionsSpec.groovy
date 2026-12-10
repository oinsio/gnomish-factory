package com.github.oinsio.gnomish.adapter.tracker.inmemory

import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionReading
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef
import com.github.oinsio.gnomish.app.port.tracker.ConditionTask
import com.github.oinsio.gnomish.app.port.tracker.ConditionText
import com.github.oinsio.gnomish.app.port.tracker.StateLabels
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * The reference adapter's condition tasks beyond what the contract suite asks of every adapter
 * (FR10, FR11, FR15, FR16 of add-subscription-limit-gate): the choices the port leaves to an
 * adapter — a record over a closed or unknown condition task creates one, a minted reference never
 * names a task, an unknown reference is refused — and the label edits each write makes.
 */
class InMemoryConditionsSpec extends Specification {

    private static final ConditionKey KEY = new ConditionKey('claude', 'default')
    private static final ConditionText TEXT = new ConditionText('provider hold', 'close it to end the hold')
    private static final ConditionRecord FIRST = record(1)
    private static final ConditionRecord SECOND = record(2)

    private final InMemoryTracker tracker = new InMemoryTracker()
    private final InMemoryConditionHarness human = new InMemoryConditionHarness(tracker)

    // FR5, FR16: a closed condition task is never reopened, and the hold is still recorded
    def "recording over a condition #shape creates a new condition task"() {
        given:
        def ref = tracker.recordCondition(null, FIRST, TEXT)
        if (byHuman) {
            human.closeAsHuman(ref)
        } else {
            tracker.closeCondition(ref)
        }
        def target = unknownTarget ? new ConditionRef('condition-404') : ref

        when:
        def written = tracker.recordCondition(target, SECOND, TEXT)

        then:
        written != ref
        tracker.listConditions() == [
            new ConditionTask(written, new ConditionReading.Written(SECOND), false)
        ]

        where:
        shape | byHuman | unknownTarget
        'a human closed' | true | false
        'the factory closed' | false | false
        'the tracker never held' | false | true
    }

    // FR11: a rewritten record keeps the called-human fact
    def "recording over a condition that called a human keeps it called"() {
        given:
        def ref = tracker.recordCondition(null, FIRST, TEXT)
        tracker.callHumanOnCondition(ref)

        when:
        tracker.recordCondition(ref, SECOND, TEXT)

        then:
        tracker.listConditions() == [
            new ConditionTask(ref, new ConditionReading.Written(SECOND), true)
        ]
    }

    // FR11: calling a human on a closed condition task does not reopen it
    def "calling a human on a closed condition leaves it closed"() {
        given:
        def ref = tracker.recordCondition(null, FIRST, TEXT)
        tracker.closeCondition(ref)

        when:
        tracker.callHumanOnCondition(ref)

        then:
        tracker.listConditions() == []
        human.labels(ref).closed()
    }

    // FR15: a condition task's reference spelled as a task names no task
    def "a minted reference skips every id the task map holds"() {
        given:
        new InMemoryTrackerHarness(tracker).seed(new TaskRef('condition-1'),
                new TaskSnapshot('condition-1', UntrustedText.tracker('t'), UntrustedText.tracker('b')),
                new TrackerTaskState.Ready(), AbortFacts.none())

        expect:
        tracker.recordCondition(null, FIRST, TEXT) == new ConditionRef('condition-2')
        tracker.recordCondition(null, FIRST, TEXT) == new ConditionRef('condition-3')
    }

    def "#operation of a reference the tracker never minted is refused"() {
        when:
        call(tracker)

        then:
        def e = thrown(IllegalArgumentException)
        e.message.contains('condition-404')

        where:
        operation | call
        'closeCondition' | { InMemoryTracker t ->
            t.closeCondition(new ConditionRef('condition-404'))
        }
        'callHumanOnCondition' | { InMemoryTracker t ->
            t.callHumanOnCondition(new ConditionRef('condition-404'))
        }
    }

    // D9: a human may put any state on a condition task; the ready label changes no listing fact
    def "a condition wearing the ready state wears the ready label, still listed, its called-human fact unchanged"() {
        given:
        def ref = tracker.recordCondition(null, FIRST, TEXT)

        when:
        human.putReadyState(ref)

        then:
        human.labels(ref) == StateLabels.readyOnly()
        tracker.listConditions() == [
            new ConditionTask(ref, new ConditionReading.Written(FIRST), false)
        ]
    }

    def "a human close and a factory close leave the same closed item"() {
        given:
        def byHuman = tracker.recordCondition(null, FIRST, TEXT)
        def byFactory = tracker.recordCondition(null, FIRST, TEXT)

        when:
        human.closeAsHuman(byHuman)
        tracker.closeCondition(byFactory)

        then:
        human.labels(byHuman) == new StateLabels(false, false, false, false, true)
        human.labels(byFactory) == human.labels(byHuman)
    }

    def "#edit sets its own label and keeps every other"() {
        given:
        def item = new ConditionItem(FIRST, TEXT, before)

        expect:
        change(item).labels() == after
        change(item).record() == FIRST

        where:
        edit | before | change || after
        'closing' | new StateLabels(true, true, true, true, false) | { ConditionItem i ->
            i.closed()
        } || new StateLabels(true, true, true, true, true)
        'closing' | new StateLabels(false, false, false, false, false) | { ConditionItem i ->
            i.closed()
        } || new StateLabels(false, false, false, false, true)
        'calling a human' | new StateLabels(true, true, false, true, true) | { ConditionItem i ->
            i.calledHuman()
        } || new StateLabels(true, true, true, true, true)
        'calling a human' | new StateLabels(false, false, false, false, false) | { ConditionItem i ->
            i.calledHuman()
        } || new StateLabels(false, false, true, false, false)
        'wearing ready' | new StateLabels(false, true, true, true, true) | { ConditionItem i ->
            i.wearingReady()
        } || new StateLabels(true, true, true, true, true)
        'wearing ready' | new StateLabels(false, false, false, false, false) | { ConditionItem i ->
            i.wearingReady()
        } || new StateLabels(true, false, false, false, false)
    }

    private static ConditionRecord record(int strikes) {
        new ConditionRecord(KEY, 'quota', ModelScope.ALL, Instant.parse('2026-12-09T15:00:00Z'), strikes, 'inst-1', Instant.parse('2026-12-09T10:00:00Z'))
    }
}
