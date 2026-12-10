package com.github.oinsio.gnomish.app.serve

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.tracker.ConditionReading
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef
import com.github.oinsio.gnomish.app.port.tracker.ConditionTask
import com.github.oinsio.gnomish.operatorevent.OperatorEvent

/**
 * NFR-S1 of add-subscription-limit-gate, design D11 (requirement "A condition only holds"): an open
 * condition task whose record cannot be read holds no claim of the daemon, and the daemon names it in
 * one WARN — once while the listing shows it, again only after it left the listing and came back.
 */
class FeedUnreadableConditionSpec extends FeedConditionLinesSpecBase {

    // Scenario: lifecycle/provider-conditions / An unreadable record holds nothing
    def "NFR-S1: an unreadable condition task holds no claim and is named in one WARN per instance"() {
        given:
        ready(3)
        extra << new ConditionTask(new ConditionRef('77'), new ConditionReading.Unreadable(), false)
        def feed = feed()

        when:
        def states = (1..2).collect { feed.step() }

        then: 'nothing holds the feed, and the condition task is named once'
        states == [
            FeedState.FILLING,
            FeedState.FILLING
        ]
        lines(Level.WARN).isEmpty()
        unreadableLines.list*.formattedMessage == [
            OperatorEvent.PROVIDER_CONDITION_UNREADABLE.head() + 'provider condition task 77 has a record that'
            + ' cannot be read: it holds nothing; correct its record or close it'
        ]
        unreadableLines.list*.level == [Level.WARN]

        when: 'it leaves the listing and comes back unreadable'
        extra.clear()
        feed.step()
        extra << new ConditionTask(new ConditionRef('77'), new ConditionReading.Unreadable(), false)
        feed.step()

        then: 'it is named again'
        unreadableLines.list.size() == 2
    }
}
