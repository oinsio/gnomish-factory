package com.github.oinsio.gnomish.status

import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.CheckResult
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import java.time.Instant
import spock.lang.Specification

/**
 * FR24, UX2 of harden-verification-integrity: the round listing of a tracker report — every recorded
 * round under the stage its record names, with the lines that hang under it today — and its fit to
 * a budget: the oldest rounds shortened to their summary line first, then omitted, one line saying
 * how far and naming {@code gnomish usage}.
 */
class RoundListingSpec extends Specification {

    private static AttemptRecord round(String stage, int number, List<CheckResult> checks = [], List<Denial> denials = []) {
        AttemptRecords.identified('T-1', stage, AttemptRecords.TOKEN, number, AttemptRecord.Result.PASSED, Instant.EPOCH,
                checks, ExecutorUsage.none(), denials, Stop.none())
    }

    private static CheckResult advisoryLint() {
        new CheckResult(new CheckRef(0, UntrustedText.manifest('command:./lint')),
                new Verdict.Fail([
                    new Finding('unused import', 'A.java:1', null)
                ]), Duration.ofMillis(5), Severity.ADVISORY, [])
    }

    private static Denial denial() {
        Denial.unidentified(new Finding('egress denied', 'evil.example:443', null))
    }

    private static String listing(List<AttemptRecord> rounds, int budget = Integer.MAX_VALUE) {
        new RoundListing(rounds, ReportPlane.COMMENT).fitted(budget)
    }

    private static final List<AttemptRecord> HISTORY = [
        round('lint', 0, [advisoryLint()]),
        round('build', 0),
        round('build', 1, [], [denial()])
    ]

    private static final String FULL = '''Rounds:
  Stage lint:
    Round 0: passed (0 checks passed, 1 advisory, 5ms)
      advisory: command:./lint: unused import (A.java:1)
  Stage build:
    Round 0: passed (no checks)
    Round 1: passed (no checks)
      egress denial: egress denied (evil.example:443)
'''

    def "FR24: a history with no round says so"() {
        expect:
        listing([]) == 'Rounds: none recorded\n'
    }

    // FR24, UX2: stage by stage, each round with its check lines and its denials
    def "FR24: every round is listed under the stage its record names, with the lines under it"() {
        expect:
        listing(HISTORY) == FULL
    }

    def "FR24: a stage met again after another stage opens its heading again"() {
        when:
        def text = listing([
            round('a', 0),
            round('b', 0),
            round('a', 1)
        ])

        then:
        text.readLines().findAll {
            it.startsWith('  Stage ')
        } == [
            '  Stage a:',
            '  Stage b:',
            '  Stage a:'
        ]
    }

    /** A round of {@code stage} whose advisory lint check reported three findings. */
    private static AttemptRecord noted(String stage, int number) {
        def findings = (1..3).collect {
            new Finding("finding ${it}", "${stage}.${number}", null)
        }
        round(stage, number, [
            new CheckResult(new CheckRef(0, UntrustedText.manifest('command:./lint')), new Verdict.Fail(findings),
            Duration.ofMillis(5), Severity.ADVISORY, [])
        ])
    }

    private static final List<AttemptRecord> NOTED = [
        noted('lint', 0),
        noted('build', 0),
        noted('build', 1)
    ]

    private static String summary(int number) {
        "    Round ${number}: passed (0 checks passed, 1 advisory, 5ms)\n"
    }

    private static String notes(String stage, int number) {
        (1..3).collect {
            "      advisory: command:./lint: finding ${it} (${stage}.${number})\n"
        }.join()
    }

    private static String notice(String counts) {
        "  (${counts}; `gnomish usage` lists every round in full)\n"
    }

    private static final String NOTED_FULL = 'Rounds:\n  Stage lint:\n' + summary(0) + notes('lint', 0) +
    '  Stage build:\n' + summary(0) + notes('build', 0) + summary(1) + notes('build', 1)

    def "FR24: a listing that fits its budget exactly is listed in full"() {
        expect:
        listing(NOTED, NOTED_FULL.length()) == NOTED_FULL
    }

    // FR24: one character short, the oldest round keeps its summary line only, and one line says so
    def "FR24: over the budget the oldest round is shortened to its summary line first"() {
        when:
        def text = listing(NOTED, NOTED_FULL.length() - 1)

        then:
        text == 'Rounds:\n' + notice('1 earlier rounds listed by their summary line only') + '  Stage lint:\n' +
                summary(0) + '  Stage build:\n' + summary(0) + notes('build', 0) + summary(1) + notes('build', 1)
    }

    def "FR24: shortening goes on from the oldest round until the listing fits"() {
        given:
        def shortenedOnce = listing(NOTED, NOTED_FULL.length() - 1)

        when:
        def text = listing(NOTED, shortenedOnce.length() - 1)

        then: 'the next round is shortened too, and the newest keeps its lines'
        text == 'Rounds:\n' + notice('2 earlier rounds listed by their summary line only') + '  Stage lint:\n' +
                summary(0) + '  Stage build:\n' + summary(0) + summary(1) + notes('build', 1)
    }

    def "FR24: when even every summary line is too long, the oldest rounds are omitted and counted"() {
        given:
        def allSummaries = 'Rounds:\n' + notice('3 earlier rounds listed by their summary line only') +
                '  Stage lint:\n' + summary(0) + '  Stage build:\n' + summary(0) + summary(1)

        expect: 'every summary line fits its exact length'
        listing(NOTED, allSummaries.length()) == allSummaries

        when: 'one character less'
        def text = listing(NOTED, allSummaries.length() - 1)

        then: 'the oldest round is left out, and its stage heading with it'
        text == 'Rounds:\n' + notice('2 earlier rounds listed by their summary line only and 1 omitted') +
                '  Stage build:\n' + summary(0) + summary(1)
    }

    def "FR24: a budget nothing fits leaves the heading and the line that counts every round omitted"() {
        expect:
        listing(NOTED, 0) == 'Rounds:\n' + notice('0 earlier rounds listed by their summary line only and 3 omitted')
    }
}
