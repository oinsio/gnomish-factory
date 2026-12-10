package com.github.oinsio.gnomish.app.lease

import com.github.oinsio.gnomish.app.port.tracker.ClaimResult
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionReading
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef
import com.github.oinsio.gnomish.app.port.tracker.ConditionTask
import com.github.oinsio.gnomish.app.port.tracker.ConditionText
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.ModelScope
import java.time.Instant
import spock.lang.Specification

/**
 * FR9, FR16 of add-subscription-limit-gate over FR13 of harden-task-branch-contract: the
 * epoch-recording decorator forwards the condition-task surface unchanged, and marking a claimed
 * task as held neither begins nor ends the tenure — the release that follows it does.
 */
class EpochRecordingTrackerConditionSpec extends Specification {

    static final TaskRef REF = new TaskRef('PROJ-1')
    static final ConditionRef CONDITION = new ConditionRef('PROJ-7')
    static final ConditionKey KEY = new ConditionKey('claude', 'default')
    static final ConditionIdentity HELD = new ConditionIdentity(KEY, ModelScope.ALL)
    static final ConditionRecord RECORD =
    new ConditionRecord(KEY, 'quota', ModelScope.ALL, null, 0, 'gnomish-a-1', Instant.EPOCH)
    static final ConditionText TEXT = new ConditionText('held', 'close it to end the hold')

    def delegate = Mock(Tracker)
    def book = new ClaimEpochBook()
    def tracker = new EpochRecordingTracker(delegate, book)

    def "marking a held task keeps the tenure"() {
        given:
        delegate.claim(REF, 'gnomish-a-1') >> new ClaimResult.Acquired(new ClaimEpoch(42))
        tracker.claim(REF, 'gnomish-a-1')

        when:
        tracker.markHeld(REF, HELD, 'held until 15:00')

        then:
        1 * delegate.markHeld(REF, HELD, 'held until 15:00')
        book.epochFor('PROJ-1').orElse(null) == new ClaimEpoch(42)
    }

    def "the condition operations are forwarded and answer with the tracker's own values"() {
        given:
        def listed = [
            new ConditionTask(CONDITION, new ConditionReading.Written(RECORD), false)
        ]

        when:
        def read = tracker.listConditions()
        def written = tracker.recordCondition(null, RECORD, TEXT)
        tracker.closeCondition(CONDITION)
        tracker.callHumanOnCondition(CONDITION)

        then:
        1 * delegate.listConditions() >> listed
        1 * delegate.recordCondition(null, RECORD, TEXT) >> CONDITION
        1 * delegate.closeCondition(CONDITION)
        1 * delegate.callHumanOnCondition(CONDITION)
        read.is(listed)
        written.is(CONDITION)
    }
}
