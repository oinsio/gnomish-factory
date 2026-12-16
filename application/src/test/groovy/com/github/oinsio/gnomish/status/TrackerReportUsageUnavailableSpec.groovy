package com.github.oinsio.gnomish.status

import static com.github.oinsio.gnomish.status.TrackerReportFixtures.finish

import com.github.oinsio.gnomish.app.port.git.RecordedRounds
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.UsageFold
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR10, NFR-R1 of fix-untruthful-operator-reports (design D8 as amended 2026-12-16, D11 row {@code
 * RecordedUsage}): a finish report whose usage cannot be stated says so under the usage heading and
 * still closes with its trailer — a history that could not be read, rounds that fold to other totals
 * than the task records, and a history with no round. The usage that can be stated is {@code
 * TrackerReportUsageSpec}.
 */
class TrackerReportUsageUnavailableSpec extends Specification {

    /** The usage block of {@code lines}: from the usage heading to the round listing's heading. */
    private static List<String> usageBlock(List<String> lines) {
        lines.subList(lines.indexOf(UsageMarkdownRenderer.HEADING), lines.indexOf(RoundListing.HEADING))
    }

    // Scenario: tracker/tracker-take / An unreadable history is said
    def "FR10: an unreadable history is one usage line naming why, and the report still closes with its trailer"() {
        when:
        def text = finish(RecordedRounds.unavailable(UntrustedText.factory('no task branch was found in the clone')))
        def lines = text.readLines()

        then:
        lines.indexOf('Usage unavailable — no task branch was found in the clone') ==
                lines.indexOf(UsageMarkdownRenderer.HEADING) + 2
        lines.contains('Rounds: unavailable — no task branch was found in the clone')
        !lines.any { it.startsWith('Elapsed') || it.startsWith('Totals') }
        text.endsWith('\nBranch: gnomish/T-1')
    }

    // Scenario: tracker/tracker-take / A record that disagrees with itself is said
    def "FR10: rounds that fold to other totals than the task records are named, with no figure, never rendered as checked"() {
        given:
        def rounds = TrackerReportUsageSpec.threeStages()
        def other = UsageFold.foldAll(rounds.take(1))

        when:
        def text = TrackerReport.of(TrackerReportFixtures.CONTEXT, new Position.PipelineEnd(), other,
                RecordedRounds.found(rounds)).renderFinish('\nBranch: gnomish/T-1')
        def lines = text.readLines()

        then: 'the usage block is the heading and the one line naming gnomish usage'
        usageBlock(lines) == [
            UsageMarkdownRenderer.HEADING,
            '',
            'Usage unavailable — the recorded rounds fold to other totals than the task records; '
            + '`gnomish usage` names both',
            ''
        ]

        and: 'no time, token or cost figure of the usage anywhere in the report, and no claim it was checked'
        !lines.any {
            it.startsWith('Elapsed') || it.startsWith('Totals') || it.startsWith('Source:') || it.startsWith('| ')
        }
        !text.contains('tokens ') && !text.contains('$')

        and: 'the report is still whole: the rounds are listed and it closes with its trailer'
        lines.contains('  Stage implement:')
        text.endsWith('\nBranch: gnomish/T-1')
    }

    def "FR10: a history with no round says so under the usage heading"() {
        when:
        def lines = finish(RecordedRounds.found([])).readLines()

        then:
        lines.indexOf('No rounds are recorded on the task branch.') == lines.indexOf(UsageMarkdownRenderer.HEADING) + 2
        lines.indexOf('Rounds: none recorded') == lines.indexOf('No rounds are recorded on the task branch.') + 2
    }
}
