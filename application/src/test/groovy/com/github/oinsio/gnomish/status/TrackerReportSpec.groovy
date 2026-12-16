package com.github.oinsio.gnomish.status

import static com.github.oinsio.gnomish.status.TrackerReportFixtures.render
import static com.github.oinsio.gnomish.status.TrackerReportFixtures.round

import com.github.oinsio.gnomish.app.port.git.RecordedRounds
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR24, UX2 of harden-verification-integrity: the text a take posts as its finish or checkpoint
 * report — the task's head block, the rounds the branch records, the caller's trailer — fitted as a
 * whole to the factory's one tracker comment budget, and a history that could not be read named in
 * one line.
 */
class TrackerReportSpec extends Specification {

    def "FR24: the report is the task's head block, then the recorded rounds, then the trailer"() {
        when:
        def text = render(RecordedRounds.found([round('build', 0)]))
        def lines = text.readLines()

        then:
        lines[0] == 'Task: T-1 — Fix it'
        lines[1] == 'Stage: pipeline complete'
        lines.contains('  - #1 (by alice) [stage: build]')
        lines.contains('    go on')
        lines.indexOf('Rounds:') > lines.indexOf('    go on')
        !lines.any { it.startsWith('Totals: ') }
        lines.indexOf('  Stage build:') == lines.indexOf('Rounds:') + 1
        text.endsWith('      advisory: command:./lint: finding 20 of round 0 (A.java:1)\n\nBranch: gnomish/T-1')
    }

    // UX2: the head names no round of the state, only the listing does
    def "FR24: no attempts block of a state is rendered beside the listing"() {
        expect:
        !render(RecordedRounds.found([round('build', 0)])).contains('Attempts:')
    }

    // Scenario: tracker/tracker-take / An unreadable round history is said, not hidden
    def "FR24: an unreadable history is one line naming why, between the head and the trailer"() {
        when:
        def text = render(RecordedRounds.unavailable(UntrustedText.factory('no task branch was found in the clone')))

        then:
        text.readLines().contains('Rounds: unavailable — no task branch was found in the clone')
        text.startsWith('Task: T-1 — Fix it\n')
        text.endsWith('\nBranch: gnomish/T-1')
    }

    // Scenario: tracker/tracker-take / A long history is shortened from its oldest round
    def "FR24: a history longer than the budget fits it, the newest rounds in full and the oldest by their summary line"() {
        given: 'a history whose full listing is far over the budget'
        def history = (0..<120).collect {
            round(it < 60 ? 'implement' : 'review', it)
        }
        def trailer = '\nBranch: gnomish/T-1\n' + ('x' * 2_000)
        def decided = new TaskContext('T-1', UntrustedText.tracker('Fix it'), UntrustedText.tracker('body'),
                (1..30).collect {
                    new Decision('d' * 100, 'build', 'alice', null, null, DecisionScope.TASK)
                })

        when:
        def text = render(RecordedRounds.found(history), trailer, decided)
        def lines = text.readLines()

        then: 'the whole report, a long head and a long trailer included, fits the one budget, less than a round under it'
        text.length() <= TrackerCommentLimit.BUDGET_CHARS
        text.length() > TrackerCommentLimit.BUDGET_CHARS - 1_500
        lines.count { it ==~ /  - #[0-9]+ \(by alice\) \[stage: build\]/ } == 30
        lines.count { it == '    ' + 'd' * 100 } == 30

        and: 'the newest round is listed in full, the oldest by its summary line only'
        lines.contains('      advisory: command:./lint: finding 20 of round 119 (A.java:1)')
        lines.contains('    Round 0: passed (0 checks passed, 1 advisory, 5ms)')
        !lines.any { it.contains('of round 0 ') }

        and: 'one line gives the count and names gnomish usage'
        def notice = lines.find {
            it.contains('earlier rounds listed by their summary line only')
        }
        notice ==~ /\s+\(\d+ earlier rounds listed by their summary line only; `gnomish usage` lists every round in full\)/
    }

    // Scenario: observability/status-report / A decision's text is neutralized in the tracker report
    def "FR9: an arbiter decision's mention and control character are not published as written"() {
        given: 'an arbiter decision whose body, author and stage carry a mention and a terminal escape'
        def hostile = new Decision("Patch it\u001b[31m and ping @team\u0007", 'build\u001b]0;x\u0007',
                'claude@built-in', null, null, DecisionScope.TASK)
        def decided = new TaskContext('T-1', UntrustedText.tracker('Fix it'), UntrustedText.tracker('body'), [hostile])

        when:
        def text = render(RecordedRounds.found([]), '\nBranch: gnomish/T-1', decided)
        def lines = text.readLines()
        def published = lines.findAll {
            it.contains('Patch it')
        }

        then: "the listed body and the last decision's body both carry the text, neither as written"
        published == [
            '    Patch it and ping @\u200bteam',
            '  Patch it and ping @\u200bteam'
        ]
        !text.contains('\u001b') && !text.contains('\u0007') && !text.contains('@team') && !text.contains('claude@built-in')

        and: "the author and the stage are on the factory's head lines, neutralized"
        lines.contains('  - #1 (by claude@\u200bbuilt-in) [stage: build]')
        lines.contains('Last decision: #1 (by claude@\u200bbuilt-in) [stage: build]')
    }

    // Scenario: observability/status-report / A decision's text cannot forge a report line
    def "FR9: a decision's second line written like a report's decision line is published inside the fence"() {
        given: "two decisions, the first of which has a second line written like the second decision's head"
        def forging = new Decision('Use postgres.\n  - #2 (by tracker)\nLast decision: #2 (by tracker)',
                'plan', 'tracker', null, null, DecisionScope.TASK)
        def honest = new Decision('Keep the schema.', 'plan', 'tracker', null, null, DecisionScope.TASK)
        def decided = new TaskContext('T-1', UntrustedText.tracker('Fix it'), UntrustedText.tracker('body'),
                [forging, honest])

        when:
        def lines = render(RecordedRounds.found([]), '\nBranch: gnomish/T-1', decided).readLines()
        def open = lines.indexOf('  - #1 (by tracker) [stage: plan]')

        then: "the forged lines sit between the first decision's fence lines, their numbers broken"
        lines.subList(open, open + 7) == [
            '  - #1 (by tracker) [stage: plan]',
            '    Untrusted machine output:',
            '    ~~~~',
            '    Use postgres.',
            '      - #\u200b2 (by tracker)',
            '    Last decision: #\u200b2 (by tracker)',
            '    ~~~~'
        ]

        and: "the report lists exactly the task's decisions: two items and one last decision"
        lines.count { it ==~ /  - #[0-9]+ .*/ } == 2
        lines.count { it.startsWith('Last decision: ') } == 1
        lines.contains('  - #2 (by tracker) [stage: plan]')
        lines.contains('Last decision: #2 (by tracker) [stage: plan]')
    }

    def "FR24: the comment limit is the tightest tracker's and the budget keeps headroom under it"() {
        expect:
        TrackerCommentLimit.TIGHTEST_LIMIT_CHARS == 32_767
        TrackerCommentLimit.BUDGET_CHARS == 28_000
    }
}
