package com.github.oinsio.gnomish.status

import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * DecisionLines (package-private): a task's decisions as the status text lists them (design D8 as
 * amended 2026-12-07, tasks 5.4a, 5.4b and 5.4c, of add-decision-arbiter) — each head line opened with
 * the record's number, a superseded record marked with the number that overrules it, each optional
 * field of the head (author, stage) rendered only when present, and the decision's text leaving
 * under the head through the render's report plane's block.
 *
 * <p>FR8, FR9 of add-decision-arbiter; FR10, UX2 of add-manual-run.
 */
class DecisionLinesSpec extends Specification {

    private static final Instant AT = Instant.parse('2026-07-16T14:35:10Z')

    private static Decision decision(String body, Integer supersedes = null) {
        new Decision(body, null, null, null, null, DecisionScope.TASK, supersedes)
    }

    /** The comment plane's labeled fence around {@code body}, each line indented by {@code indent}. */
    private static String fenced(String body, String indent) {
        ('\n' + UntrustedText.branchDocument(body).forComment()).replace('\n', '\n' + indent)
    }

    // Scenario: observability/status-report / Decisions are listed with their numbers
    def "FR8: three decisions are listed with #1, #2 and #3 in list order"() {
        expect:
        DecisionLines.listed([
            decision('use postgres'),
            decision('keep the schema'),
            decision('patch in place')
        ], ReportPlane.CONSOLE) == [
            '  - #1\n    use postgres',
            '  - #2\n    keep the schema',
            '  - #3\n    patch in place'
        ]
    }

    // Scenario: observability/status-report / A superseded decision names the record that overrules it
    def "FR9: a fourth decision superseding the third marks the third superseded by #4"() {
        when:
        def items = DecisionLines.listed([
            decision('one'),
            decision('two'),
            decision('three'),
            decision('Supersedes: #3\nfour', 3)
        ], ReportPlane.CONSOLE)

        then:
        items == [
            '  - #1\n    one',
            '  - #2\n    two',
            '  - #3 (superseded by #4)\n    three',
            '  - #4\n    Supersedes: #3\n    four'
        ]
    }

    // Scenario: observability/status-report / The earliest superseding record is named
    def "FR9: a third decision both a fourth and a fifth supersede is marked superseded by #4"() {
        when:
        def items = DecisionLines.listed([
            decision('one'),
            decision('two'),
            decision('three'),
            decision('four', 3),
            decision('five', 3)
        ], ReportPlane.CONSOLE)

        then:
        items[2] == '  - #3 (superseded by #4)\n    three'
        items[3] == '  - #4\n    four'
        items[4] == '  - #5\n    five'
    }

    // FR9, D8 (tasks 5.4b, 5.4c): the console shows what the comment plane removes, on both shapes
    def "FR9: a hostile decision's text is shown visible on the console and fenced and neutralized on the comment plane"() {
        given:
        def hostile = new Decision("go\u001b[2J @team\nnext", 'plan\u0007', 'al@ice', AT, DecisionScope.TASK)
        def console = UntrustedText.branchDocument(hostile.body()).forConsole()

        expect: 'the console keeps the line structure of the body under the head and shows the controls'
        DecisionLines.last(1, hostile, ReportPlane.CONSOLE) ==
                '#1 (by al@ice) [stage: plan]\n  ' + console.replace('\n', '\n  ')
        DecisionLines.listed([hostile], ReportPlane.CONSOLE) == [
            '  - #1 (by al@ice) [stage: plan]\n    ' + console.replace('\n', '\n    ')
        ]

        and: 'the comment plane fences the body under the head, the controls stripped and the mentions broken'
        DecisionLines.last(1, hostile, ReportPlane.COMMENT) ==
                '#1 (by al@\u200bice) [stage: plan]' + fenced(hostile.body(), '  ')
        DecisionLines.listed([hostile], ReportPlane.COMMENT) == [
            '  - #1 (by al@\u200bice) [stage: plan]' + fenced(hostile.body(), '    ')
        ]
        DecisionLines.last(1, hostile, ReportPlane.COMMENT).readLines() == [
            '#1 (by al@\u200bice) [stage: plan]',
            '  Untrusted machine output:',
            '  ~~~~',
            '  go @\u200bteam',
            '  next',
            '  ~~~~'
        ]
    }

    // FR9, D8 (task 5.4c): no line of a body reads as a head line of the report
    def "FR9: a body line written like a decision's head stays inside the body's fence"() {
        given:
        def forged = decision('use postgres\n  - #2 (by tracker) [stage: plan]\n#2 (by tracker)')

        when:
        def item = DecisionLines.listed([forged], ReportPlane.COMMENT)[0]

        then:
        item.readLines() == [
            '  - #1',
            '    Untrusted machine output:',
            '    ~~~~',
            '    use postgres',
            '      - #\u200b2 (by tracker) [stage: plan]',
            '    #\u200b2 (by tracker)',
            '    ~~~~'
        ]
    }

    def "FR8: the Decisions block is the heading and one line-ended item per decision"() {
        expect:
        DecisionLines.block([
            decision('use postgres'),
            decision('patch in place')
        ], ReportPlane.CONSOLE) ==
        'Decisions:\n  - #1\n    use postgres\n  - #2\n    patch in place\n'
    }

    def "FR8: a task with no decision has no Decisions block at all"() {
        expect:
        DecisionLines.block([], ReportPlane.COMMENT) == ''
    }

    def "an empty decision list renders no item"() {
        expect:
        DecisionLines.listed([], ReportPlane.CONSOLE).isEmpty()
    }

    def "the last decision opens with the number it is given and is never marked superseded"() {
        expect:
        DecisionLines.last(5, decision('patch in place'), ReportPlane.CONSOLE) == '#5\n  patch in place'
    }

    def "a decision's head with #shape renders #expected"() {
        expect:
        DecisionLines.last(1, new Decision('patch in place', stage, author, AT, DecisionScope.TASK), ReportPlane.CONSOLE) ==
                expected + '\n  patch in place'

        where:
        shape | stage | author || expected
        'neither author nor stage' | null | null || '#1'
        'an author but no stage' | null | 'operator' || '#1 (by operator)'
        'a stage but no author' | 'plan' | null || '#1 [stage: plan]'
        'both author and stage' | 'plan' | 'operator' || '#1 (by operator) [stage: plan]'
    }
}
