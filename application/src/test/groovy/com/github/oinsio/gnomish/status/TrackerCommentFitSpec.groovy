package com.github.oinsio.gnomish.status

import com.github.oinsio.gnomish.status.TrackerCommentFit.Part
import com.github.oinsio.gnomish.status.TrackerCommentFit.Shortening
import spock.lang.Specification

/**
 * FR8, NFR-R3, design D16 of add-decision-arbiter: the one composition owner of a growing tracker
 * publication — named parts in display order, fitted to the comment budget by one drop order, a
 * fixed part never shortened.
 */
class TrackerCommentFitSpec extends Specification {

    /** A part that is {@code full} when the budget holds it, else {@code size} characters of its letter, the steps it was asked at recorded. */
    private static Part part(Set<Shortening> steps, String full, String letter, List<Shortening> asked, int least = 0) {
        Part.shortening(steps, { Shortening step, int budget ->
            if (budget != Integer.MAX_VALUE) {
                asked << step
            }
            full.length() <= budget ? full : letter * Math.max(least, Math.min(budget, 3))
        })
    }

    // D16 as amended 2026-12-07: the fit targets the budget itself, no characters held back.
    def "NFR-R3: a publication fills the whole comment budget"() {
        given:
        def budget = TrackerCommentLimit.BUDGET_CHARS
        def parts = [
            Part.fixed('head|'),
            Part.shortening([Shortening.DECISION_LIST] as Set, { Shortening step, int room ->
                'd'.multiply(Math.min(room, budget))
            })
        ]

        expect:
        TrackerCommentFit.fitted(parts).length() == budget
    }

    // D16 as amended 2026-12-07: the delivery note is a part after the others, never shortened —
    // the shortening parts make room for it — and an empty note adds no part, no blank line.
    def "NFR-R3: a park's delivery note is a fixed last line, and the others make room for it"() {
        given:
        def budget = TrackerCommentLimit.BUDGET_CHARS
        def note = 'Note: ' + 'n' * 1_500
        def parts = [
            Part.fixed('head|'),
            Part.shortening([Shortening.DECISION_LIST] as Set, { Shortening step, int room ->
                'd'.multiply(Math.min(room, budget))
            }),
            Part.fixed('|return')
        ]

        when:
        def text = TrackerCommentFit.fitted(parts, note)

        then:
        text.length() == budget
        text.startsWith('head|d')
        text.endsWith('|return\n' + note)

        and: 'an empty note is the publication without it'
        TrackerCommentFit.fitted(parts, '') == TrackerCommentFit.fitted(parts)
        TrackerCommentFit.fitted(parts, '').endsWith('d|return')
    }

    def "D16: a publication within the budget is every part in full, in order, and nothing is asked to shorten"() {
        given:
        def asked = []
        def parts = [
            Part.fixed('head|'),
            part([Shortening.ROUNDS] as Set, 'rounds|', 'r', asked),
            Part.fixed('tail')
        ]

        expect:
        TrackerCommentFit.fittedTo(parts, 17) == 'head|rounds|tail'
        TrackerCommentFit.fitted(parts) == 'head|rounds|tail'
        asked.isEmpty()
    }

    def "D16: the first step of the drop order shortens first, and the walk stops once the whole fits"() {
        given:
        def asked = []
        def parts = [
            Part.fixed('Q'),
            part([Shortening.DECISION_LIST] as Set, 'decisions', 'd', asked),
            part([Shortening.ROUNDS] as Set, 'rounds', 'r', asked),
        ]

        when: 'the decisions in full and three characters of rounds fit'
        def text = TrackerCommentFit.fittedTo(parts, 13)

        then:
        text == 'Qdecisionsrrr'
        asked == [Shortening.ROUNDS]
    }

    def "D16: a later step is reached when the earlier one cannot fit the whole, and each part gets what the others leave"() {
        given:
        def asked = []
        def parts = [
            Part.fixed('QQ'),
            part([Shortening.DECISION_LIST] as Set, 'decisions', 'd', asked),
            part([Shortening.ROUNDS] as Set, 'rounds', 'r', asked),
        ]

        when:
        def text = TrackerCommentFit.fittedTo(parts, 6)

        then: 'rounds shortened to what the full decisions left (none), then decisions to what the rest leave,'
        and: 'and the one character the decisions freed beyond their need goes back to the rounds'
        text == 'QQdddr'
        asked == [
            Shortening.ROUNDS,
            Shortening.DECISION_LIST,
            Shortening.ROUNDS
        ]
    }

    def "NFR-R3: fixed parts are never shortened, even when they alone are over the budget"() {
        given:
        def asked = []
        def parts = [
            Part.fixed('question-' * 3),
            part([Shortening.DECISION_LIST] as Set, 'decisions', 'd', asked)
        ]

        expect: 'the shortening parts give what they can; the rest is the backstop\'s'
        TrackerCommentFit.fittedTo(parts, 5) == 'question-' * 3
        asked == [Shortening.DECISION_LIST]
    }

    def "D16: a part an earlier step shortened grows back into exactly the room the later step left"() {
        given: 'rounds whose shortest form is one character, so they stay over after their step'
        def asked = []
        def parts = [
            Part.fixed('Q'),
            part([Shortening.DECISION_LIST] as Set, 'decisions', 'd', asked),
            part([Shortening.ROUNDS] as Set, 'rounds', 'r', asked, 1),
        ]

        expect: 'rounds to one, decisions to three, then rounds back to the four left: three of them'
        TrackerCommentFit.fittedTo(parts, 8) == 'Qdddrrr'
    }

    def "D16: a collapsed part is restored whole when the room left is exactly its length"() {
        given:
        def parts = [
            Part.fixed('Q'),
            Part.collapsing(Shortening.LAST_DECISION, 'last-full', 'L'),
            part([Shortening.DECISION_LIST] as Set, 'decisions-long', 'd', []),
        ]

        expect: 'collapsed at its step, the decisions shortened, then the nine characters left hold it whole'
        TrackerCommentFit.fittedTo(parts, 13) == 'Qlast-fullddd'

        and: 'one character less, and it stays collapsed'
        TrackerCommentFit.fittedTo(parts, 12) == 'QLddd'
    }

    // FR12, D8 of fix-untruthful-operator-reports: a part of several steps takes its next form at each.
    def "FR12: a part collapsing over two steps takes its second form at the first, its third at the second, before the rounds"() {
        given:
        def asked = []
        def parts = [
            Part.fixed('Q'),
            Part.collapsing([
                Shortening.USAGE_BREAKDOWN,
                Shortening.USAGE_STAGES
            ], ['TABLES', 'TB', 't']),
            part([Shortening.ROUNDS] as Set, 'rounds', 'r', asked),
        ]

        expect:
        TrackerCommentFit.fittedTo(parts, 13) == 'QTABLESrounds'
        TrackerCommentFit.fittedTo(parts, 12) == 'QTBrounds'
        TrackerCommentFit.fittedTo(parts, 8) == 'Qtrounds'
        asked.isEmpty()
    }

    // FR12, D8 of fix-untruthful-operator-reports: the first step of the drop order regrows too.
    def "FR12: a part of the first step grows back whole into exactly the room a later step freed"() {
        given:
        def parts = [
            Part.fixed('Q'),
            Part.collapsing(Shortening.USAGE_BREAKDOWN, 'BBBB', 'b'),
            part([Shortening.ROUNDS] as Set, 'roundsXX', 'r', []),
        ]

        expect: 'the rounds shortened to three leave four characters: the part whole'
        TrackerCommentFit.fittedTo(parts, 8) == 'QBBBBrrr'

        and: 'one character less, and it stays collapsed'
        TrackerCommentFit.fittedTo(parts, 7) == 'Qbrrr'
    }
}
