package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import spock.lang.Specification

/**
 * The stage visit value (design D1, D3 of model-task-run-aggregate; D7 of add-signal-transitions):
 * a positive number, and an entry reason a signalled visit carries and the later visits at the same
 * stage keep (D13 as amended).
 *
 * <p>Implements FR1 of model-task-run-aggregate; FR6, FR12 of add-signal-transitions (tasks 3.1, 7.6a, 7.6b).
 */
class StageVisitSpec extends Specification {

    static final EntryReason REASON = new EntryReason(new RuleRef('review', new Signal('needs-revision')), SignalSource.STAGE)

    def "the first visit is number 1, opened by the start, with no reason"() {
        expect:
        StageVisit.first() == new StageVisit(1, VisitOpening.STARTED, Optional.empty())
    }

    // FR12, D13: the reason lasts as long as the position
    def "the visit after one a signal opened, itself opened #opening, is numbered one higher and #what the reason"() {
        given:
        def signalled = new StageVisit(4, VisitOpening.SIGNALLED, Optional.of(REASON))

        expect:
        signalled.next(opening) == new StageVisit(5, opening, Optional.ofNullable(kept))

        where:
        opening | kept
        VisitOpening.RESUMED | REASON
        VisitOpening.DECIDED | REASON
        VisitOpening.STARTED | null
        VisitOpening.ADVANCED | null
        VisitOpening.APPROVED | null
        what = kept == null ? 'drops' : 'keeps'
    }

    def "a reason is kept over any number of returns and decisions at one stage, until the task leaves it"() {
        given:
        def later = StageVisit.first().signalled(REASON, []).next(VisitOpening.DECIDED).next(VisitOpening.RESUMED)

        expect:
        later == new StageVisit(4, VisitOpening.RESUMED, Optional.of(REASON))
        later.next(VisitOpening.ADVANCED).next(VisitOpening.RESUMED) == new StageVisit(6, VisitOpening.RESUMED, Optional.empty())
    }

    def "a visit with no reason hands none on: #opening"() {
        expect:
        new StageVisit(4, VisitOpening.ADVANCED).next(opening) == new StageVisit(5, opening, Optional.empty())

        where:
        opening << VisitOpening.values() - VisitOpening.SIGNALLED
    }

    def "a signalled visit is numbered one higher and carries its reason"() {
        expect:
        new StageVisit(4, VisitOpening.ADVANCED).signalled(REASON, []) == new StageVisit(5, VisitOpening.SIGNALLED, Optional.of(REASON))
    }

    def "a number below one is refused: #number"() {
        when:
        new StageVisit(number, VisitOpening.STARTED)

        then:
        thrown(IllegalArgumentException)

        where:
        number << [0, -1]
    }

    // FR12, D13: `resumed` and `decided` may carry a reason or none; the other four admit one form
    def "a visit opened #opening, reason present #withReason, is #verdict"() {
        when:
        def refusal = null
        try {
            new StageVisit(1, opening, withReason ? Optional.of(REASON) : Optional.empty())
        } catch (IllegalArgumentException e) {
            refusal = e.message
        }

        then:
        (refusal == null) == admitted
        admitted || refusal == "StageVisit.reason ${rule}, opening ${opening}"

        where:
        opening | withReason | admitted | rule
        VisitOpening.SIGNALLED | true | true | null
        VisitOpening.SIGNALLED | false | false | 'must be present on a signalled visit'
        VisitOpening.RESUMED | true | true | null
        VisitOpening.RESUMED | false | true | null
        VisitOpening.DECIDED | true | true | null
        VisitOpening.DECIDED | false | true | null
        VisitOpening.STARTED | true | false | 'must be absent on a visit that changed the stage without a signal'
        VisitOpening.STARTED | false | true | null
        VisitOpening.ADVANCED | true | false | 'must be absent on a visit that changed the stage without a signal'
        VisitOpening.ADVANCED | false | true | null
        VisitOpening.APPROVED | true | false | 'must be absent on a visit that changed the stage without a signal'
        VisitOpening.APPROVED | false | true | null
        verdict = admitted ? 'admitted' : 'refused'
    }

    def "a signal opened the visit only when its opening is signalled, never because it kept a reason: #visit.opening()"() {
        expect:
        visit.openedBySignal() == expected

        where:
        visit | expected
        new StageVisit(5, VisitOpening.SIGNALLED, Optional.of(REASON)) | Optional.of(REASON)
        new StageVisit(5, VisitOpening.RESUMED, Optional.of(REASON)) | Optional.empty()
        new StageVisit(5, VisitOpening.DECIDED, Optional.of(REASON)) | Optional.empty()
        new StageVisit(5, VisitOpening.RESUMED) | Optional.empty()
        new StageVisit(5, VisitOpening.ADVANCED) | Optional.empty()
    }

    def "next refuses the signalled opening, which only signalled opens with a reason"() {
        when:
        StageVisit.first().next(VisitOpening.SIGNALLED)

        then:
        thrown(IllegalArgumentException)

        when: 'from a visit that has a reason to hand on'
        StageVisit.first().signalled(REASON, []).next(VisitOpening.SIGNALLED)

        then:
        thrown(IllegalArgumentException)
    }

    // FR12, D13 as amended: a decision number exactly when a decision gave the signal
    def "a visit opened #opening whose signal came from #source, decision number #number, is #verdict"() {
        when:
        def refusal = null
        def visit = null
        try {
            visit = new StageVisit(5, opening, Optional.of(reasonOf(source)), number)
        } catch (IllegalArgumentException e) {
            refusal = e.message
        }

        then:
        (refusal == null) == admitted
        admitted ? visit.decision() == number : refusal.startsWith("StageVisit.decision must be ${rule}")

        where:
        [opening, source, number] << [
            [
                VisitOpening.SIGNALLED,
                VisitOpening.RESUMED,
                VisitOpening.DECIDED
            ],
            SignalSource.values(),
            [
                OptionalInt.empty(),
                OptionalInt.of(1),
                OptionalInt.of(3)
            ]
        ].combinations()
        admitted = (source == SignalSource.STAGE) == number.empty
        rule = source == SignalSource.STAGE ? 'absent' : 'present'
        verdict = admitted ? 'admitted' : 'refused'
    }

    def "a decision number below one is refused: #number"() {
        when:
        new StageVisit(5, VisitOpening.SIGNALLED, Optional.of(reasonOf(SignalSource.HUMAN)), OptionalInt.of(number))

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == "StageVisit.decision must be positive, got ${number}"

        where:
        number << [0, -1]
    }

    def "a decision number on a visit with no reason is refused: #opening"() {
        when:
        new StageVisit(5, opening, Optional.empty(), OptionalInt.of(1))

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message.startsWith('StageVisit.decision must be absent')

        where:
        opening << VisitOpening.values() - VisitOpening.SIGNALLED
    }

    // The shorter constructor is no way around the number: it states that no decision gave the signal
    def "the constructor without a number refuses a reason of the source #source"() {
        when:
        new StageVisit(5, opening, Optional.of(reasonOf(source)))

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message.startsWith('StageVisit.decision must be present')

        where:
        [source, opening] << [
            [
                SignalSource.ARBITER,
                SignalSource.HUMAN
            ],
            [
                VisitOpening.SIGNALLED,
                VisitOpening.RESUMED,
                VisitOpening.DECIDED
            ]
        ].combinations()
    }

    def "a visit a decision's signal opens carries its number, which returns and decisions keep and a move drops"() {
        given:
        def moved = StageVisit.first().signalled(reasonOf(SignalSource.ARBITER), 3)

        expect:
        moved == new StageVisit(2, VisitOpening.SIGNALLED, Optional.of(reasonOf(SignalSource.ARBITER)), OptionalInt.of(3))
        moved.next(VisitOpening.DECIDED).next(VisitOpening.RESUMED) ==
                new StageVisit(4, VisitOpening.RESUMED, Optional.of(reasonOf(SignalSource.ARBITER)), OptionalInt.of(3))
        moved.next(opening) == new StageVisit(3, opening)

        where:
        opening << [
            VisitOpening.STARTED,
            VisitOpening.ADVANCED,
            VisitOpening.APPROVED
        ]
    }

    def "a stage's signal opened by a number, and a decision's without one, are refused where the visit is opened"() {
        when:
        open.call(StageVisit.first())

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message.startsWith("StageVisit.decision must be ${rule}")

        where:
        rule | open
        'absent' | { StageVisit it ->
            it.signalled(REASON, 1)
        }
        'present' | { StageVisit it ->
            it.signalled(reasonOf(SignalSource.HUMAN), [])
        }
    }

    private static EntryReason reasonOf(SignalSource source) {
        new EntryReason(REASON.rule(), source)
    }
}
