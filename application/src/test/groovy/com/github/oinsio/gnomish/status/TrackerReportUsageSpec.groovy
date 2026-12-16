package com.github.oinsio.gnomish.status

import static com.github.oinsio.gnomish.status.TrackerReportFixtures.finish
import static com.github.oinsio.gnomish.status.UsageMarkdownRounds.START
import static com.github.oinsio.gnomish.status.UsageMarkdownRounds.agreed
import static com.github.oinsio.gnomish.status.UsageMarkdownRounds.check
import static com.github.oinsio.gnomish.status.UsageMarkdownRounds.gnome
import static com.github.oinsio.gnomish.status.UsageMarkdownRounds.priced
import static com.github.oinsio.gnomish.status.UsageMarkdownRounds.round

import com.github.oinsio.gnomish.app.port.git.RecordedRounds
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.Participants
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TokenUsage
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import spock.lang.Specification

/**
 * FR10, UX3, UX4, NFR-R1, NFR-S1 of fix-untruthful-operator-reports (design D8): the finish report
 * carries the task's usage — the parts {@code gnomish usage --markdown} renders, from the rounds the
 * report lists and the task's totals — in place of the head's totals line, its elapsed time ending
 * where the last recorded round ends. The reports that state no usage — an unreadable history, a
 * record that disagrees with itself, a history with no round — are {@code
 * TrackerReportUsageUnavailableSpec}.
 */
class TrackerReportUsageSpec extends Specification {

    /** plan: one round; implement: a failed round, then a passed one; review: one round. */
    static List<AttemptRecord> threeStages() {
        [
            round('plan', 0, 0, [
                gnome(60, priced('opus', new TokenUsage(100, 10, 0, 0), '0.10'))
            ], [check(20)]),
            AttemptRecords.identified(AttemptRecords.TASK_ID, 'implement', RoundToken.of(String.format('%040x', 2)), 0,
            AttemptRecord.Result.QUALITY_FAILURE, START.plusSeconds(600), [check(30)],
            [
                gnome(120, priced('opus', new TokenUsage(200, 20, 0, 0), '0.20'))
            ], [], Stop.none()),
            round('implement', 1, 2, [
                gnome(90, priced('opus', new TokenUsage(300, 30, 0, 0), '0.30'))
            ], [check(40)]),
            round('review', 0, 3, [
                gnome(30, priced('sonnet', new TokenUsage(10, 1, 0, 0), '0.01'))
            ], [check(10)]),
        ]
    }

    // Scenario: tracker/tracker-take / A delivered task carries its usage
    def "FR10: a delivered task's report names the three times, the rounds, tokens and cost, and a row per stage"() {
        given:
        def rounds = threeStages()

        when:
        def text = finish(RecordedRounds.found(rounds))
        def lines = text.readLines()

        then: 'the two lines of totals, the elapsed time ending at the last round: its start, 30 s of agent, 10 s of checks'
        lines.contains('Elapsed from the first round: 30 min 40 s, time parked for a human included; '
                + 'agent time 5 min, checks time 1 min 40 s.')
        lines.contains('Rounds 4, tokens 671, cost $0.6100.')

        and: 'one row per stage with its rounds, agent time, checks time and tokens'
        lines.contains('| plan | 1 | 1 min | 20 s | 110 | $0.1000 |')
        lines.contains('| implement | 2 | 3 min 30 s | 1 min 10 s | 550 | $0.5000 |')
        lines.contains('| review | 1 | 30 s | 10 s | 11 | $0.0100 |')

        and: "the usage is the usage renderer's text, between the head and the listing, and the head has no totals line"
        def usage = new UsageMarkdownRenderer().renderRecorded(agreed(rounds))
        [
            usage.heading(),
            usage.totals(),
            usage.stages(),
            usage.breakdown(),
            usage.source()
        ].every {
            text.contains(it)
        }
        lines.indexOf('Stage: pipeline complete') <lines.indexOf(UsageMarkdownRenderer.HEADING)
        lines.indexOf(usage.source()) + 2 == lines.indexOf('Rounds:')
        !lines.any { it.startsWith('Totals') }
        text.endsWith('\nBranch: gnomish/T-1')
    }

    // Scenario: tracker/tracker-take / A large figure is shown with a unit
    def "UX4: a large token count carries a unit and an hour-long round is spelled in hours, minutes and seconds"() {
        given:
        def rounds = [
            round('build', 0, 0, [
                gnome(3725, priced('opus', new TokenUsage(141_200_000, 0, 0, 0), '1'))
            ])
        ]

        when:
        def lines = finish(RecordedRounds.found(rounds)).readLines()

        then:
        lines.contains('Elapsed from the first round: 1 h 2 min 5 s, time parked for a human included; '
                + 'agent time 1 h 2 min 5 s, checks time 0 s.')
        lines.contains('Rounds 1, tokens 141.2M, cost $1.00.')
    }

    // Scenario: tracker/tracker-take / An incomplete cost is a lower bound
    def "FR10: a round with unpriced tokens makes the cost 'at least' the priced sum and names what is missing"() {
        given:
        def rounds = [
            round('review', 0, 0, [
                gnome(10, priced('opus', new TokenUsage(1, 1, 0, 0), '2.5')),
                Participants.verdict('claude', 0, priced('haiku', new TokenUsage(7, 3, 0, 0), null))
            ])
        ]

        when:
        def lines = finish(RecordedRounds.found(rounds)).readLines()

        then:
        lines.contains('Rounds 1, tokens 12, cost at least $2.50; cost incomplete: 10 tokens unpriced.')
        lines.contains('| review | 1 | 10 s | 0 s | 12 | at least $2.50; cost incomplete: 10 tokens unpriced |')
    }

    // Scenario: tracker/tracker-take / A stage name cannot break the table
    def "NFR-S1: a stage name with a pipe and a line break stays one row with every other row's columns"() {
        given:
        def hostile = 'build | 9 | 9 s |\n## Injected'
        def rounds = [
            round(hostile, 0, 0, [
                gnome(10, priced('opus', new TokenUsage(5, 0, 0, 0), '0.01'))
            ]),
            round('review', 0, 1, [
                gnome(10, priced('opus\n| x |', new TokenUsage(5, 0, 0, 0), '0.01'))
            ]),
        ]

        when:
        def text = finish(RecordedRounds.found(rounds))
        def lines = text.readLines()
        def tableRows = lines.findAll { it.startsWith('| ') }
        def stageRows = tableRows.findAll { it.endsWith(' | $0.0100 |') }

        then: 'one row per stage, the hostile one included, each split into the columns of the header'
        stageRows.size() == 2
        stageRows.every {
            cells(it) == cells('| Stage | Rounds | Agent time | Checks time | Tokens | Cost |')
        }
        stageRows[0].startsWith('| build \\| 9 \\| 9 s \\| #')
        stageRows[0].contains(' Injected | 1 | 10 s |')

        and: 'no heading and no line was added: the model id is one row of the model table too'
        !lines.contains('## Injected')
        lines.count { it.startsWith('| opus') } == 2
        lines.findAll { it.startsWith('| opus') }.every { cells(it) == 6 }
    }

    /** The number of a row's cells: the pipes no backslash escapes, less the one that opens it. */
    private static int cells(String row) {
        row.split(/(?<!\\)\|/, -1).length - 2
    }
}
