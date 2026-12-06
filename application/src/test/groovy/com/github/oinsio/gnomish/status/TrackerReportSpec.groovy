package com.github.oinsio.gnomish.status

import com.github.oinsio.gnomish.app.port.git.RecordedRounds
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.CheckResult
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import java.time.Instant
import spock.lang.Specification

/**
 * FR24, UX2 of harden-verification-integrity: the text a take posts as its finish or checkpoint
 * report — the task's head block, the rounds the branch records, the caller's trailer — fitted as a
 * whole to the factory's one tracker comment budget, and a history that could not be read named in
 * one line.
 */
class TrackerReportSpec extends Specification {

    private static final TaskContext CONTEXT = new TaskContext('T-1', UntrustedText.tracker('Fix it'),
    UntrustedText.tracker('body'), [
        new Decision('go on', 'build', 'alice', null, null)
    ])

    private static AttemptRecord round(String stage, int number) {
        def check = new CheckResult(new CheckRef(0, UntrustedText.manifest('command:./lint')),
                new Verdict.Fail((1..20).collect {
                    new Finding("finding ${it} of round ${number}", 'A.java:1', null)
                }),
                Duration.ofMillis(5), Severity.ADVISORY)
        AttemptRecords.identified('T-1', stage, AttemptRecords.TOKEN, number, AttemptRecord.Result.PASSED, Instant.EPOCH,
                [check], ExecutorUsage.none(), [], Stop.none())
    }

    private static String render(RecordedRounds rounds, String trailer = '\nBranch: gnomish/T-1',
            TaskContext context = CONTEXT) {
        TrackerReport.of(context, new Position.PipelineEnd(), UsageSnapshot.EMPTY, rounds).render(trailer)
    }

    def "FR24: the report is the task's head block, then the recorded rounds, then the trailer"() {
        when:
        def text = render(RecordedRounds.found([round('build', 0)]))
        def lines = text.readLines()

        then:
        lines[0] == 'Task: T-1 — Fix it'
        lines[1] == 'Stage: pipeline complete'
        lines.contains('  - go on (by alice) [stage: build]')
        lines.indexOf('Rounds:') > lines.findIndexOf {
            it.startsWith('Totals: ')
        }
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
                    new Decision('d' * 100, 'build', 'alice', null, null)
                })

        when:
        def text = render(RecordedRounds.found(history), trailer, decided)
        def lines = text.readLines()

        then: 'the whole report, a long head and a long trailer included, fits the one budget, less than a round under it'
        text.length() <= TrackerCommentLimit.BUDGET_CHARS
        text.length() > TrackerCommentLimit.BUDGET_CHARS - 1_500
        lines.count { it.startsWith('  - ' + 'd' * 100) } == 30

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

    def "FR24: the comment limit is the tightest tracker's and the budget keeps headroom under it"() {
        expect:
        TrackerCommentLimit.TIGHTEST_LIMIT_CHARS == 32_767
        TrackerCommentLimit.BUDGET_CHARS == 28_000
    }
}
