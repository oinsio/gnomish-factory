package com.github.oinsio.gnomish.dashboard

import static com.github.oinsio.gnomish.testsupport.DashboardHistoryFixtures.render
import static com.github.oinsio.gnomish.testsupport.DashboardHistoryFixtures.segmentWidths

import com.github.oinsio.gnomish.serveobservability.LedgerTokenUsage
import com.github.oinsio.gnomish.serveobservability.OutcomeCounts
import java.time.Duration
import java.time.LocalDate
import spock.lang.Specification

/**
 * Verifies the per-model token block (tasks 3.6, 3.8 of redesign-dashboard):
 * bars captioned with the cache share, compact counts carrying their exact
 * values, and never the status palette on spend.
 *
 * FR7, FR9, UX3 of redesign-dashboard.
 */
class DashboardTokensBlockSpec extends Specification {

    // FR7: the token bar carries the same promise as the outcome bar.
    def "a marginal token class stays visible and the model bar fills exactly"() {
        given: 'one input token against 299 read from cache'
        def history = new LedgerHistoryView([], ['sonnet': new LedgerTokenUsage(1L, 0L, 0L, 299L)], 300L, 0)

        when:
        def html = render(history)

        then:
        segmentWidths(html).sum() == 100
        html.contains('style="width:1%;background:var(--seg-in)"')
        html.contains('style="width:99%;background:var(--seg-cache-read)"')
    }

    // FR7, FR9: the cache share leads the caption, and every count carries its exact value.
    // Scenario: observability/dashboard-page / Token bars lead with the cache share
    // Scenario: observability/dashboard-page / Compact count with exact hover
    def "a model's bar is captioned with its integer cache share and compact in/out counts"() {
        given: 'input 3.7K, output 28.8K, cacheCreation 25.6K, cacheRead 4.7644M'
        def history = new LedgerHistoryView(
                [
                    new DayOutcomeCounts(LocalDate.parse('2026-08-05'), new OutcomeCounts(1, 0, 0, 0), 0, Duration.ZERO)
                ],
                [claude: new LedgerTokenUsage(3700, 28_800, 25_600, 4_764_400)], 4_822_500L, 0)

        when:
        def html = render(history)

        then: 'cacheRead(4764400) + cacheCreation(25600) of the 4822500 total is 99%'
        html.contains('<div class="bar-note">99% from cache · in 3.7K · out 28.8K</div>')

        and: 'the model total is compact with the exact value on hover (FR9)'
        html.contains('title="4822500">4.82M</span>')

        and: 'the bar names every segment for a reader who cannot see it'
        html.contains('role="img" aria-label="4764400 cache read, 25600 cache creation, '
                + '3700 input, 28800 output"')
    }

    // FR7: spend is never coloured with the status palette — a large number is not an alarm.
    // Scenario: observability/dashboard-page / Token bars lead with the cache share
    def "every bar segment comes from the spend palette"() {
        given: 'a mix where all four segments clear one percent and so all four are drawn'
        def history = new LedgerHistoryView([], [claude: new LedgerTokenUsage(100_000, 200_000, 300_000, 400_000)], 1_000_000L, 0)

        when:
        def html = render(history)

        then:
        html.contains('style="width:40%;background:var(--seg-cache-read)"')
        html.contains('style="width:30%;background:var(--seg-cache-write)"')
        html.contains('style="width:10%;background:var(--seg-in)"')
        html.contains('style="width:20%;background:var(--seg-out)"')

        and:
        !html.contains('background:var(--bad-fg)')
        !html.contains('background:var(--warn-dot)')
    }

    // FR7: zero cache says so — a 0% would read as a cache that exists and is failing.
    // Scenario: observability/dashboard-page / Model without cache
    def "a model with no cache traffic says the cache is not in use"() {
        given:
        def history = new LedgerHistoryView([], [claude: new LedgerTokenUsage(10, 5, 0, 0)], 15L, 0)

        when:
        def html = render(history)

        then:
        html.contains('cache not in use · in 10 · out 5')
        !html.contains('0% from cache')
    }

    // UX3: a refresh must not reshuffle rows under the reader's eye.
    def "models render in id order regardless of the map's own order"() {
        given:
        def history = new LedgerHistoryView([], [
            zeta: new LedgerTokenUsage(1, 1, 0, 0),
            alpha: new LedgerTokenUsage(1, 1, 0, 0)
        ], 4L, 0)

        when:
        def html = render(history)

        then: 'both models are present — an absent one would make the index comparison vacuous'
        html.contains('>alpha<')
        html.contains('>zeta<')
        html.indexOf('>alpha<') <html.indexOf('>zeta<')
    }

    // The heading's period comes from the outcome days; token usage recorded in a
    // window with no finished task renders the grand total alone, with no period.
    def "token usage with no finished tasks renders the grand total without a period"() {
        given:
        def history = new LedgerHistoryView([], [claude: new LedgerTokenUsage(10, 5, 0, 0)], 15L, 0)

        when:
        def html = render(history)

        then:
        html.contains('<h2 class="card__title">Tokens</h2>' +
                '<span class="card__meta"><span class="num" title="15">15</span></span></div>')
    }

    def "the heading carries the grand total across models and its empty state when there is none"() {
        given:
        def history = new LedgerHistoryView([], [
            a: new LedgerTokenUsage(1000, 0, 0, 0),
            b: new LedgerTokenUsage(500, 0, 0, 0)
        ], 1500L, 0)

        expect:
        render(history).contains('<span class="num" title="1500">1.5K</span>')

        and: 'with no models there is no total to state, so the heading carries no meta slot at all'
        def empty = render(new LedgerHistoryView([], [:], 0L, 0))
        empty.contains('No token usage recorded yet')
        empty.contains('<h2 class="card__title">Tokens</h2></div>')
    }

    // FR17 of define-executor-contract: the grand total is the aggregator's figure; the renderer
    //     shows the value it is handed and adds nothing across models itself
    def "the heading shows the view's grand total as given, never a sum of its own"() {
        given: 'a total the per-model figures do not add up to, so only a displayed value matches'
        def history = new LedgerHistoryView([], [a: new LedgerTokenUsage(1, 0, 0, 0)], 2500L, 0)

        expect:
        render(history).contains('<span class="num" title="2500">2.5K</span>')
    }

    // FR7 of fix-untruthful-operator-reports (design D5): older lines are said in one note, by count.
    // Scenario: observability/dashboard-page / An older line is counted and said
    def "the tokens block says how many lines of an older format added no tokens"() {
        given: 'older lines that add no tokens, alone or beside current lines that spent some'
        def history = new LedgerHistoryView([], byModel, total, older)

        when:
        def html = render(history)

        then: 'the note sits inside the tokens block, after the bars'
        def block = html.substring(html.indexOf('<section class="card" id="tokens">'))
        block.substring(0, block.indexOf('</section>')).contains("<div class=\"bar-note\">${note}</div>")

        where:
        older | byModel | total || note
        3 | [:] | 0L || '3 lines of an older format added no tokens'
        3 | [claude: new LedgerTokenUsage(10, 5, 0, 0)] | 15L || '3 lines of an older format added no tokens'
        1 | [claude: new LedgerTokenUsage(10, 5, 0, 0)] | 15L || '1 line of an older format added no tokens'
    }

    // FR7 of fix-untruthful-operator-reports (design D5): a window of current lines has no note.
    // Scenario: observability/dashboard-page / A window of current lines says nothing
    def "a window of current lines carries no note about an older format"() {
        expect:
        !render(new LedgerHistoryView([], [claude: new LedgerTokenUsage(10, 5, 0, 0)], 15L, 0)).contains('older format')
        !render(new LedgerHistoryView([], [:], 0L, 0)).contains('older format')
    }
}
