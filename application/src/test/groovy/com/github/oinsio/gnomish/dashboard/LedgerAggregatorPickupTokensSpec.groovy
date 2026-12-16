package com.github.oinsio.gnomish.dashboard

import static com.github.oinsio.gnomish.testsupport.TaskOutcomeLedgerLines.inputOf
import static com.github.oinsio.gnomish.testsupport.TaskOutcomeLedgerLines.line
import static com.github.oinsio.gnomish.testsupport.TaskOutcomeLedgerLines.olderFormatLine

import com.github.oinsio.gnomish.serveobservability.ObservabilityPaths
import com.github.oinsio.gnomish.serveobservability.OutcomeCounts
import com.github.oinsio.gnomish.serveobservability.TaskOutcome
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR7 of fix-untruthful-operator-reports (design D5): the history's tokens are the sum of each
 * {@code taskOutcome} line's {@code pickupTokensByModel}, so a task parked and taken again is counted
 * once; a line of the older format, without that field, counts in its day's outcomes, adds no tokens,
 * and the view carries how many such lines the window holds. Current lines are written by the real
 * {@code LedgerJsonMapper}; the older line is the committed one (D10, the reader end of the pair).
 */
class LedgerAggregatorPickupTokensSpec extends Specification {

    static final LocalDate PARK_DAY = LocalDate.parse('2026-08-05')
    static final LocalDate DELIVERY_DAY = PARK_DAY.plusDays(1)
    static final String MODEL = 'claude-sonnet-5'

    @TempDir
    Path serveDir

    def aggregator = new LedgerAggregator()

    // Scenario: observability/dashboard-page / A returned task is counted once
    def "a task parked and delivered adds what each pickup spent, not the task's running total twice"() {
        given: 'the delivery line carries the task total of 30 million beside its own pickup of 20 million'
        write(DELIVERY_DAY, [
            line('task-7', TaskOutcome.AWAITING_HUMAN, inputOf(MODEL, 10_000_000L), inputOf(MODEL, 10_000_000L)),
            line('task-7', TaskOutcome.DELIVERED, inputOf(MODEL, 20_000_000L), inputOf(MODEL, 30_000_000L))
        ])

        when:
        def view = aggregator.aggregate(serveDir, DELIVERY_DAY, 1)

        then:
        view.tokensByModel()[MODEL].input() == 30_000_000L
        view.totalTokens() == 30_000_000L
        view.perDay()[0].counts() == new OutcomeCounts(1, 1, 0, 0)
    }

    // Scenario: observability/dashboard-page / Each day shows what was spent on it
    def "the park's day adds the park's pickup and the delivery's day the delivery's"() {
        given:
        write(PARK_DAY, [
            line('task-7', TaskOutcome.AWAITING_HUMAN, inputOf(MODEL, 10_000_000L), inputOf(MODEL, 10_000_000L))
        ])
        write(DELIVERY_DAY, [
            line('task-7', TaskOutcome.DELIVERED, inputOf(MODEL, 20_000_000L), inputOf(MODEL, 30_000_000L))
        ])

        expect: 'each day read alone adds its own lines, and the two days together add both'
        aggregator.aggregate(serveDir, PARK_DAY, 1).totalTokens() == 10_000_000L
        aggregator.aggregate(serveDir, DELIVERY_DAY, 1).totalTokens() == 20_000_000L
        aggregator.aggregate(serveDir, DELIVERY_DAY, 2).totalTokens() == 30_000_000L
    }

    // Scenario: observability/dashboard-page / An older line is counted and said
    def "three older lines count in the day bars, add no tokens, and are counted as older"() {
        given: 'the committed older line, which carries tokensByModel and no pickupTokensByModel'
        def older = olderFormatLine()
        assert older.contains('"tokensByModel"') && !older.contains('pickupTokensByModel')
        write(PARK_DAY, [older, older])
        write(DELIVERY_DAY, [
            older,
            line('delivered', inputOf('gpt', 5L))
        ])

        when:
        def view = aggregator.aggregate(serveDir, DELIVERY_DAY, 2)

        then: 'the outcomes are in the day bars'
        view.perDay()*.counts() == [
            new OutcomeCounts(2, 0, 0, 0),
            new OutcomeCounts(2, 0, 0, 0)
        ]

        and: 'only the current line adds tokens'
        view.tokensByModel() == inputOf('gpt', 5L)
        view.totalTokens() == 5L

        and:
        view.olderFormatLines() == 3
    }

    // Scenario: observability/dashboard-page / A window of current lines says nothing
    def "a window of current lines carries no older line"() {
        given:
        write(PARK_DAY, [
            line('aborted', inputOf(MODEL, 1L))
        ])
        write(DELIVERY_DAY, [
            line('delivered', [:]),
            line('revoked', inputOf(MODEL, 2L))
        ])

        expect:
        aggregator.aggregate(serveDir, DELIVERY_DAY, 2).olderFormatLines() == 0
    }

    def "a line whose outcome is not counted is not counted as older either"() {
        given:
        write(DELIVERY_DAY, [
            olderFormatLine().replace('"outcome":"delivered"', '"outcome":"decomposed"')
        ])

        expect:
        aggregator.aggregate(serveDir, DELIVERY_DAY, 1).olderFormatLines() == 0
    }

    private void write(LocalDate date, List<String> lines) {
        Path file = ObservabilityPaths.ledgerFile(serveDir, date)
        Files.createDirectories(file.parent)
        Files.writeString(file, lines.join('\n') + '\n', StandardCharsets.UTF_8)
    }
}
