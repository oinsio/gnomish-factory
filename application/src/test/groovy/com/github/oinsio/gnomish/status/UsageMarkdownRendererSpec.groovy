package com.github.oinsio.gnomish.status

import static com.github.oinsio.gnomish.status.UsageMarkdownRounds.START
import static com.github.oinsio.gnomish.status.UsageMarkdownRounds.agreed
import static com.github.oinsio.gnomish.status.UsageMarkdownRounds.canonicalRounds
import static com.github.oinsio.gnomish.status.UsageMarkdownRounds.gnome
import static com.github.oinsio.gnomish.status.UsageMarkdownRounds.priced
import static com.github.oinsio.gnomish.status.UsageMarkdownRounds.round
import static com.github.oinsio.gnomish.status.UsageMarkdownRounds.smallRounds

import com.github.oinsio.gnomish.domain.engine.ExecutorRole
import com.github.oinsio.gnomish.domain.engine.ParticipantUsage
import com.github.oinsio.gnomish.domain.engine.Participants
import com.github.oinsio.gnomish.domain.engine.TokenUsage
import com.github.oinsio.gnomish.domain.engine.UsageFold
import com.github.oinsio.gnomish.domain.engine.UsageProvenance
import spock.lang.Specification

/**
 * FR20, G5, M6 of define-executor-contract (design D16); FR10, UX3, UX4 of
 * fix-untruthful-operator-reports (design D8): the Markdown usage renderer names its parts — the
 * totals lines, a per-stage table, a per-role and a per-model table in a collapsed block — every
 * token and cost figure taken from the one usage fold and shown compact, the cost a stated lower
 * bound when it is incomplete, the elapsed time ending at the instant the caller passes. Built from
 * the canonical in-memory rounds of {@link UsageMarkdownRounds}.
 */
class UsageMarkdownRendererSpec extends Specification {

    def renderer = new UsageMarkdownRenderer()

    /** The integer cells of one column of the table under {@code heading}, the total row left out. */
    private static List<Long> column(String report, String heading, int index) {
        def lines = report.readLines()
        def from = lines.indexOf(heading) + 4
        lines.subList(from, lines.size()).takeWhile { it.startsWith('|') }
        .findAll { !it.startsWith('| **Total**') }
        .collect {
            it.replaceAll(/ \|$/, '').split(/ \| /)[index].trim() as long
        }
    }

    // Scenario: cli/task-inspection / Markdown usage carries the stage, role and model tables
    def "FR20, G5, UX4: the totals lines, the stage table and the collapsed role and model tables, in compact figures"() {
        given:
        def rounds = canonicalRounds()

        when:
        def parts = renderer.render(agreed(rounds), START.plusSeconds(3 * 3600 + 120))

        then: 'UX3: the times, then the rounds, tokens and cost, as two lines read without the tables'
        parts.heading() == UsageMarkdownRenderer.HEADING
        parts.totals() == 'Elapsed from the first round: 3 h 2 min, time parked for a human included; ' +
                'agent time 3 min 30 s, checks time 1 min 30 s.\n\n' +
                'Rounds 3, tokens 14.6k, cost at least $1.06; cost incomplete: 134 tokens unpriced.'

        and: 'one stage row per stage in run order, the multi-round stage with both rounds and both votes'
        parts.stages().startsWith('### Time, tokens and cost per stage\n')
        parts.stages().contains('| implement | 2 | 3 min | 1 min 30 s | 14.6k | at least $1.05; cost incomplete: 134 tokens unpriced |')
        parts.stages().contains('| review | 1 | 30 s | 0 s | 11 | $0.0100 |')
        parts.stages().indexOf('| implement |') <parts.stages().indexOf('| review |')
        parts.stages().endsWith('| **Total** | 3 | 3 min 30 s | 1 min 30 s | 14.6k | at least $1.06; cost incomplete: 134 tokens unpriced |')

        and: 'roles by record name with their render labels, models by id, inside one collapsed block'
        parts.breakdown().startsWith('<details>\n<summary>Tokens per role and per model</summary>\n\n### Tokens per role\n')
        parts.breakdown().endsWith('\n\n</details>')
        parts.breakdown().contains('| transform (gnome) | 310 | 31 | 3.0k | 11.0k | 14.3k |')
        parts.breakdown().contains('| verdict (judge) | 90 | 9 | 0 | 190 | 289 |')
        parts.breakdown().contains('| haiku | 90 | 9 | 0 | 190 | 289 |')
        parts.breakdown().contains('| opus | 300 | 30 | 3.0k | 11.0k | 14.3k |')
        parts.source().startsWith('Source: 3 rounds recorded on the task branch')

        and: 'the report is the parts, in order, a blank line between two'
        parts.joined() == [
            parts.heading(),
            parts.totals(),
            parts.stages(),
            parts.breakdown(),
            parts.source()
        ].join('\n\n')
    }

    def "FR20, G5: the per-stage sum equals the per-role sum equals the per-model sum equals the snapshot"() {
        given:
        def rounds = smallRounds()
        def snapshot = UsageFold.foldAll(rounds)
        def expected = UsageFold.count(UsageFold.total(snapshot))

        when:
        def report = renderer.render(agreed(rounds), START).joined()

        then:
        expected == 770
        column(report, '### Time, tokens and cost per stage', 4).sum() == expected
        column(report, '### Tokens per role', 5).sum() == expected
        column(report, '### Tokens per model', 5).sum() == expected
        report.contains('| **Total** | 3 | 3 min 30 s | 1 min 30 s | 770 |')
    }

    def "D8, NFR-R1: the elapsed time ends at the instant the caller passes, and nothing else moves with it"() {
        given:
        def rounds = canonicalRounds()

        when:
        def early = renderer.render(agreed(rounds), START.plusSeconds(3725))
        def late = renderer.render(agreed(rounds), START.plusSeconds(3725 + 3600))

        then:
        early.totals().startsWith('Elapsed from the first round: 1 h 2 min 5 s,')
        late.totals().startsWith('Elapsed from the first round: 2 h 2 min 5 s,')
        early.stages() == late.stages()
        early.breakdown() == late.breakdown()
    }

    // Scenario: cli/task-inspection / Markdown states the lower bound
    def "FR20: one judge vote with no cost makes every cost it touches 'at least' the priced sum, naming the unpriced tokens"() {
        given:
        def rounds = [
            round('review', 0, 0, [
                gnome(10, priced('opus', new TokenUsage(1, 1, 0, 0), '2.5')),
                Participants.verdict('claude', 0, priced('haiku', new TokenUsage(7, 3, 0, 0), null))
            ])
        ]

        when:
        def parts = renderer.render(agreed(rounds), START)

        then:
        parts.totals().endsWith(', cost at least $2.50; cost incomplete: 10 tokens unpriced.')
        parts.stages().contains('| review | 1 | 10 s | 0 s | 12 | at least $2.50; cost incomplete: 10 tokens unpriced |')
    }

    def "FR20: a role is shown as #label"() {
        given:
        def entry = new ParticipantUsage(role, 'x', role == ExecutorRole.VERDICT ? 0 : null, UsageProvenance.REPORTED,
                null, [], priced('m', new TokenUsage(1, 0, 0, 0), '0.1'))
        def rounds = [round('s', 0, 0, [entry])]

        expect:
        renderer.render(agreed(rounds), START).breakdown().contains('| ' + label + ' | 1 | 0 | 0 | 0 | 1 |')

        where:
        role || label
        ExecutorRole.TRANSFORM || 'transform (gnome)'
        ExecutorRole.VERDICT || 'verdict (judge)'
        ExecutorRole.DECISION || 'decision (arbiter)'
        ExecutorRole.EFFECT || 'effect'
    }

    def "FR20: a clock behind the first round's writer shows no negative elapsed time"() {
        given:
        def rounds = [
            round('s', 0, 0, [
                gnome(5, priced('m', new TokenUsage(1, 0, 0, 0), '0.1'))
            ])
        ]

        expect:
        renderer.render(agreed(rounds), START.minusSeconds(90)).totals()
                .startsWith('Elapsed from the first round: 0 s,')
    }

    def "FR20: no rounds renders the heading and a sentence, no empty tables"() {
        when:
        def parts = renderer.render(agreed([]), START)

        then:
        parts == new UsageMarkdown(UsageMarkdownRenderer.HEADING, 'No rounds are recorded on the task branch.', '', '', '')
        parts.joined() == UsageMarkdownRenderer.HEADING + '\n\nNo rounds are recorded on the task branch.'
    }
}
