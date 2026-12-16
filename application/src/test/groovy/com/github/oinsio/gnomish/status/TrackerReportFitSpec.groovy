package com.github.oinsio.gnomish.status

import static com.github.oinsio.gnomish.status.TrackerReportFixtures.finish
import static com.github.oinsio.gnomish.status.TrackerReportFixtures.render
import static com.github.oinsio.gnomish.status.TrackerReportFixtures.round
import static com.github.oinsio.gnomish.status.UsageMarkdownRounds.agreed

import com.github.oinsio.gnomish.app.port.git.RecordedRounds
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR8, NFR-R3, design D16 of add-decision-arbiter: the finish and checkpoint report as named parts
 * of the one comment fit — the round list collapses first, then the repeat of the newest decision,
 * and a park's delivery note is a part of its own that never shortens. FR12 of
 * fix-untruthful-operator-reports (design D8): a finish report's role and model tables leave its
 * usage first, then its stage table, before any round of the listing is shortened.
 */
class TrackerReportFitSpec extends Specification {

    // FR8, NFR-R3, D16 of add-decision-arbiter: the round list is the first part the fit shortens.
    // Scenario: observability/status-report / Rounds collapse before decisions
    def "D16: a report over the budget whose decision list alone fits lists every decision and collapses its oldest rounds"() {
        given: 'rounds and decisions together over the budget, the decisions alone well within it'
        def history = (0..<40).collect { round('build', it) }
        def decided = new TaskContext('T-1', UntrustedText.tracker('Fix it'), UntrustedText.tracker('body'),
                (1..20).collect {
                    new Decision("decision ${it} " + 'd' * 400, 'build', 'alice', null, null, DecisionScope.TASK)
                })

        when:
        def text = render(RecordedRounds.found(history), '\nBranch: gnomish/T-1', decided)
        def lines = text.readLines()

        then: 'within the fit, every decision listed in full with its number, the last one repeated'
        text.length() <= TrackerCommentLimit.BUDGET_CHARS
        (1..20).every { n ->
            lines.contains("  - #${n} (by alice) [stage: build]".toString())
        }
        !text.contains('decisions not listed here')
        lines.contains('Last decision: #20 (by alice) [stage: build]')

        and: 'the oldest rounds collapsed, the newest in full'
        lines.any {
            it.contains('earlier rounds listed by their summary line only')
        }
        !lines.any { it.contains('of round 0 ') }
        lines.contains('      advisory: command:./lint: finding 20 of round 39 (A.java:1)')
    }

    // D16 (as amended 2026-12-07, task 6.4): after the rounds, the report's repeat of the newest
    //     decision keeps its head line only — the list above still carries its text — before any
    //     record leaves the list.
    // Scenario: observability/status-report / The repeat of the newest decision collapses before the list shortens
    def "D16: a finish report over the budget with its rounds collapsed lists every decision and keeps only the repeat's head line"() {
        given: 'three decisions, the newest long enough that its repeat alone pushes the report over the budget'
        def decided = new TaskContext('T-1', UntrustedText.tracker('Fix it'), UntrustedText.tracker('body'), [
            new Decision('first', 'plan', 'alice', null, null, DecisionScope.TASK),
            new Decision('second', 'plan', 'alice', null, null, DecisionScope.TASK),
            new Decision('S' + 'l' * 15_000 + 'E', 'build', 'alice', null, null, DecisionScope.TASK)
        ])

        when:
        def text = render(RecordedRounds.found([round('build', 0)]), '\nBranch: gnomish/T-1', decided)
        def lines = text.readLines()

        then: 'every decision listed, the newest with its whole text'
        text.length() <= TrackerCommentLimit.BUDGET_CHARS
        lines.contains('  - #1 (by alice) [stage: plan]')
        lines.contains('  - #2 (by alice) [stage: plan]')
        lines.contains('  - #3 (by alice) [stage: build]')
        !text.contains('decisions not listed here')
        text.count('S' + 'l' * 15_000 + 'E') == 1

        and: 'the repeat keeps only its head line'
        lines.contains('Last decision: #3 (its text: `gnomish status`)')
        lines.contains('    Round 0: passed (0 checks passed, 1 advisory, 5ms)')
        text.endsWith('\nBranch: gnomish/T-1')
    }

    // D16 as amended 2026-12-07 (task 6.4a): a checkpoint park's delivery note is the report's last
    //     line, after the trailer, and the report is fitted to the budget with it.
    def "NFR-R3: a report filling the budget carries a park's delivery note whole, within the budget"() {
        given:
        def decided = new TaskContext('T-1', UntrustedText.tracker('Fix it'), UntrustedText.tracker('body'),
                (1..60).collect {
                    new Decision("decision ${it} " + 'd' * 600, 'build', 'alice', null, null, DecisionScope.TASK)
                })
        def note = 'Note: origin is behind this park — branch gnomish/' + 'T' * 1_500 + ' could not be pushed.'
        def report = TrackerReport.of(decided, new Position.PipelineEnd(), UsageSnapshot.EMPTY,
                RecordedRounds.found([round('build', 0)]))

        when:
        def text = report.render('\nBranch: gnomish/T-1', note)

        then:
        text.length() <= TrackerCommentLimit.BUDGET_CHARS
        text.endsWith('\nBranch: gnomish/T-1\n' + note)
        text.contains('decisions not listed here')

        and: 'an empty note adds nothing'
        report.render('\nBranch: gnomish/T-1', '') == report.render('\nBranch: gnomish/T-1')
    }

    private static final String TABLES = '(the role and model tables are left out to fit the comment; ' +
    '`gnomish usage` prints the full usage)'
    private static final String ALL_TABLES = '(the stage, role and model tables are left out to fit the comment; ' +
    '`gnomish usage` prints the full usage)'

    // FR12 of fix-untruthful-operator-reports (D8): the trailer grows a character past each step's
    //     edge, so the fit is walked one step at a time over the same rounds.
    // Scenario: tracker/tracker-take / A long report keeps the totals
    def "FR12: a finish report over the budget drops the role and model tables, then the stage table, before any round, and keeps its totals"() {
        given:
        def rounds = TrackerReportUsageSpec.threeStages()
        def usage = new UsageMarkdownRenderer().renderRecorded(agreed(rounds))
        def budget = TrackerCommentLimit.BUDGET_CHARS
        def at = { int pad ->
            finish(RecordedRounds.found(rounds), '\nBranch: gnomish/T-1' + 'x' * pad)
        }
        def exact = budget - at(0).length()

        when:
        def whole = at(exact)
        def noBreakdown = at(exact + 1)
        def noTables = at(exact + 1 + budget - noBreakdown.length() + 1)
        def shortRounds = at(exact + 1 + budget - noBreakdown.length() + 1 + budget - noTables.length() + 1)

        then: 'every text within the budget, its totals and its trailer kept'
        [
            whole,
            noBreakdown,
            noTables,
            shortRounds
        ].every {
            it.length() <= budget && it.contains(usage.totals()) && it.contains(usage.source()) && it.endsWith('x')
        }

        and: 'exactly at the budget: every table, no note'
        whole.length() == budget
        whole.contains(usage.stages()) && whole.contains(usage.breakdown())
        !whole.contains('left out to fit the comment')

        and: 'a character over: the role and model tables give way to a note, the stage table and every round kept'
        !noBreakdown.contains(usage.breakdown())
        noBreakdown.contains(usage.stages() + '\n\n' + TABLES + '\n\n' + usage.source())
        !noBreakdown.contains('earlier rounds listed by their summary line only')

        and: 'a character past that: the stage table goes too, every round still listed'
        !noTables.contains(usage.stages())
        noTables.contains(usage.totals() + '\n\n' + ALL_TABLES + '\n\n' + usage.source())
        !noTables.contains('earlier rounds listed by their summary line only')
        noTables.contains('    Round 0: quality failure (1 checks passed, 30000ms)')

        and: 'only then are the rounds shortened'
        shortRounds.contains(usage.totals() + '\n\n' + ALL_TABLES + '\n\n' + usage.source())
        shortRounds.contains('earlier rounds listed by their summary line only')
        !shortRounds.contains('Round 0: quality failure')
    }

    // FR12 (D8): a usage with no tables has nothing to drop and so no note, however long the report.
    def "FR12: a finish report of no round over the budget names no table left out"() {
        when:
        def text = finish(RecordedRounds.found([]), '\nBranch: gnomish/T-1' + 'x' * TrackerCommentLimit.BUDGET_CHARS)

        then:
        text.contains('No rounds are recorded on the task branch.')
        !text.contains('left out to fit the comment')
    }
}
