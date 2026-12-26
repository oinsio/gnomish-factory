package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import spock.lang.Specification

/**
 * The stage visit value (design D1, D3 of model-task-run-aggregate; D7 of add-signal-transitions):
 * a positive number, and an entry reason present exactly on a visit a signal opened.
 *
 * <p>Implements FR1 of model-task-run-aggregate; FR6 of add-signal-transitions (task 3.1).
 */
class StageVisitSpec extends Specification {

    static final EntryReason REASON = new EntryReason(new RuleRef('review', new Signal('needs-revision')), SignalSource.STAGE)

    def "the first visit is number 1, opened by the start, with no reason"() {
        expect:
        StageVisit.first() == new StageVisit(1, VisitOpening.STARTED, null)
    }

    def "the next visit is numbered one higher and carries no reason"() {
        expect:
        new StageVisit(4, VisitOpening.ADVANCED).next(VisitOpening.DECIDED) == new StageVisit(5, VisitOpening.DECIDED, null)
    }

    def "a signalled visit is numbered one higher and carries its reason"() {
        expect:
        new StageVisit(4, VisitOpening.ADVANCED).signalled(REASON) == new StageVisit(5, VisitOpening.SIGNALLED, REASON)
    }

    def "a number below one is refused: #number"() {
        when:
        new StageVisit(number, VisitOpening.STARTED)

        then:
        thrown(IllegalArgumentException)

        where:
        number << [0, -1]
    }

    def "a reason is present exactly on a signalled visit: #opening with reason #withReason"() {
        when:
        new StageVisit(1, opening, withReason ? REASON : null)

        then:
        thrown(IllegalArgumentException)

        where:
        opening | withReason
        VisitOpening.SIGNALLED | false
        VisitOpening.STARTED | true
        VisitOpening.DECIDED | true
    }

    def "next refuses the signalled opening, which only signalled opens with a reason"() {
        when:
        StageVisit.first().next(VisitOpening.SIGNALLED)

        then:
        thrown(IllegalArgumentException)
    }
}
