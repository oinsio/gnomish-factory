package com.github.oinsio.gnomish.status

import com.github.oinsio.gnomish.domain.engine.ExecutorRole
import com.github.oinsio.gnomish.domain.engine.TokenUsage
import com.github.oinsio.gnomish.domain.engine.UsageCost
import java.time.Duration
import spock.lang.Specification

/**
 * UX4, NFR-S1 of fix-untruthful-operator-reports (design D8); FR20 of define-executor-contract: the
 * cells of the Markdown usage report — a figure of 1000 and above rounded with a unit, a duration in
 * hours, minutes and seconds, a name from the task branch kept inside its cell.
 */
class UsageMarkdownCellsSpec extends Specification {

    def "UX4: the figure #figure is shown as #shown"() {
        expect:
        UsageMarkdownCells.figure(figure) == shown

        where:
        figure || shown
        0 || '0'
        999 || '999'
        1000 || '1.0k'
        1049 || '1.0k'
        1050 || '1.1k'
        14_630 || '14.6k'
        999_949 || '999.9k'
        999_950 || '1.0M'
        1_234_567 || '1.2M'
        141_200_000 || '141.2M'
        2_500_000_000 || '2.5G'
        1_234_000_000_000 || '1.2T'
        999_950_000_000_000 || '1000.0T'
        Long.MAX_VALUE || '9223372.0T'
    }

    def "UX4: the count and the four kinds of a figure are compact cells"() {
        given:
        def tokens = new TokenUsage(141_199_990, 10, 999, 1000)

        expect:
        UsageMarkdownCells.count(tokens) == '141.2M'
        UsageMarkdownCells.kinds(tokens) == '141.2M | 10 | 999 | 1.0k | 141.2M'
    }

    def "UX4: a cost cell is the cost's words with the unpriced token count compact"() {
        given:
        def unpriced = [(ExecutorRole.TRANSFORM): ['m': new TokenUsage(141_199_990, 10, 0, 0)]]

        expect:
        UsageMarkdownCells.cost(new UsageCost(new BigDecimal('2.5'), unpriced, false)) ==
                'at least $2.50; cost incomplete: 141.2M tokens unpriced'
        UsageMarkdownCells.cost(new UsageCost(new BigDecimal('1'), [:], true)) == '$1.00'
    }

    def "UX4: a duration of #seconds s is shown as #shown"() {
        expect:
        UsageMarkdownCells.duration(Duration.ofSeconds(seconds)) == shown

        where:
        seconds || shown
        0 || '0 s'
        59 || '59 s'
        60 || '1 min'
        61 || '1 min 1 s'
        3599 || '59 min 59 s'
        3600 || '1 h'
        3605 || '1 h 5 s'
        3720 || '1 h 2 min'
        3725 || '1 h 2 min 5 s'
        90_061 || '25 h 1 min 1 s'
    }

    def "UX4: a duration under a second is 0 s"() {
        expect:
        UsageMarkdownCells.duration(Duration.ofMillis(999)) == '0 s'
    }

    // FR20, NFR-S1: a name from the task branch stays inside its cell
    def "NFR-S1: a stage name from the task branch leaves through the comment plane's inline exit, its pipe escaped"() {
        expect:
        UsageMarkdownCells.name('a|b @team #12\nnext') == 'a\\|b @​team #​12 next'
    }
}
