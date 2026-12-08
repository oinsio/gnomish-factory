package com.github.oinsio.gnomish.status

import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR8, NFR-R3, design D16 of add-decision-arbiter: the decision list's short form — the newest
 * records under one line naming how many are not listed and {@code gnomish status}, numbers kept;
 * the newest text cut only at the step that allows it; no record when even the cut does not fit.
 */
class DecisionListFitSpec extends Specification {

    private static final ReportPlane PLANE = ReportPlane.COMMENT

    private static Decision decision(String body) {
        new Decision(body, 'build', 'claude@built-in', null, null, DecisionScope.TASK)
    }

    private static final List<Decision> FIVE = (1..5).collect {
        decision("decision number ${it} " + ('w' * 80))
    }

    private static String fit(List<Decision> decisions, int budget) {
        DecisionListFit.within(decisions, PLANE, budget)
    }

    def "D16: a list within the budget is the full block, and an empty list is nothing"() {
        given:
        def full = DecisionLines.block(FIVE, PLANE)

        expect:
        fit(FIVE, full.length()) == full
        fit([], 0) == ''
        fit([], -5) == ''
    }

    def "D16: over the budget the oldest records leave first, one line naming the count, the kept numbers unchanged"() {
        given:
        def full = DecisionLines.block(FIVE, PLANE)

        when: 'one character short of the full block'
        def text = fit(FIVE, full.length() - 1)
        def lines = text.readLines()

        then:
        lines[0] == 'Decisions:'
        lines[1] == '  ' + DecisionListFit.notice(1)
        lines[1] == '  (1 decisions not listed here; `gnomish status` lists every decision)'
        !lines.any { it.startsWith('  - #1 ') }
        lines.any { it.startsWith('  - #2 ') }
        lines.any { it.startsWith('  - #5 ') }
        text.length() <= full.length() - 1
    }

    def "D16: the list shortens until it fits, down to the newest record alone"() {
        given:
        def newestOnly = 'Decisions:\n  ' + DecisionListFit.notice(4) + '\n' + DecisionLines.listed(FIVE, PLANE)[4] + '\n'
        def twoNewest = 'Decisions:\n  ' + DecisionListFit.notice(3) + '\n' +
                DecisionLines.listed(FIVE, PLANE)[3..4].join('\n') + '\n'

        expect:
        fit(FIVE, twoNewest.length()) == twoNewest
        fit(FIVE, twoNewest.length() - 1) == newestOnly
        fit(FIVE, newestOnly.length()) == newestOnly

        and: 'a text shorter than the least cut is never cut: under the newest record, none is listed'
        fit(FIVE, newestOnly.length() - 1) == 'Decisions:\n  ' + DecisionListFit.notice(5) + '\n'
    }

    def "D16: at the text step the then the newest record's text is cut head and tail until the block fits"() {
        given:
        def text = 'START ' + ('t' * 6_000) + ' END'
        def decisions = [
            decision('old one'),
            decision(text)
        ]

        when:
        def block = fit(decisions, 3_000)

        then:
        block.length() <= 3_000
        block.length() > 2_500
        block.contains('  (1 decisions not listed here;')
        block.contains('  - #2 ')
        block.contains('START')
        block.contains('END')
        block.contains(' characters omitted] …')
    }

    def "D16: a single over-long record is cut, with no line about records left out"() {
        given:
        def decisions = [
            decision('S' + ('t' * 6_000) + 'E')
        ]

        when:
        def block = fit(decisions, 3_000)

        then:
        block.length() <= 3_000
        block.startsWith('Decisions:\n  - #1 ')
        !block.contains('not listed here')
    }

    def "D16: when even the least cut does not fit, no record is listed and the line counts them all"() {
        given:
        def decisions = [
            decision('a'),
            decision('b' * 6_000)
        ]

        expect:
        fit(decisions, 600) == 'Decisions:\n  ' + DecisionListFit.notice(2) + '\n'
    }

    def "the item's text cut is the carrier's own, numbers and head line unchanged"() {
        given:
        def decisions = [decision('x' * 5_000)]

        when:
        def item = DecisionLines.item(decisions, 0, PLANE, UntrustedText.MIN_CAP_CHARS)

        then:
        item.startsWith('  - #1 (by claude@\u200bbuilt-in) [stage: build]\n')
        item.contains(' characters omitted] …')
        item.length() < 1_500
    }

    def "D16: the cut goes down to the least cut the carrier makes, and no further"() {
        given: 'one record whose block, cut to the least cut, is exactly the budget'
        def decisions = [decision('b' * 5_000)]
        def least = DecisionListFit.within(decisions, PLANE, Integer.MAX_VALUE).length() - 5_000 + UntrustedText.MIN_CAP_CHARS
        def leastBlock = 'Decisions:\n' + DecisionLines.item(decisions, 0, PLANE, UntrustedText.MIN_CAP_CHARS) + '\n'

        expect: 'the record is kept, its text at the least cut'
        fit(decisions, leastBlock.length()) == leastBlock
        least <= leastBlock.length()

        and: 'one character less, and no record is listed'
        fit(decisions, leastBlock.length() - 1) == 'Decisions:\n  ' + DecisionListFit.notice(1) + '\n'
    }
}
