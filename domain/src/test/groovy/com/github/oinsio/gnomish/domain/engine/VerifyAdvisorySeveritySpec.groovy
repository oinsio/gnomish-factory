package com.github.oinsio.gnomish.domain.engine

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedCheckRounds
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyingStages
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant

/**
 * FR6, UX2 and design D5 of harden-verification-integrity: an advisory check's result is recorded
 * with its severity and counts as passed for control flow — its non-pass never stops the chain, a
 * blocking one still does — and the round's overall verdict and retry feedback are decided by the
 * blocking checks alone. Data-driven over severities and verdicts (D8, "data-driven control-flow
 * spec"); every result carries the severity its check declared, never one recomputed.
 */
class VerifyAdvisorySeveritySpec extends VerifyOrchestratorSpecBase {

    static final Verdict PASS = new Verdict.Pass(null, [])
    static final Verdict FAIL = new Verdict.Fail([
        new Finding('lint warning', 'a.java:1', null)
    ])
    static final Verdict DOWN = new Verdict.CannotVerify(UntrustedText.factory('unreachable'), UntrustedText.factory('503'))

    static final Severity B = Severity.BLOCKING
    static final Severity A = Severity.ADVISORY

    /** A shell check under {@code severity}, named by its position so every label is distinct. */
    static VerifyCheck.Executor shell(int index, Severity severity) {
        def check = command('./check-' + index)
        new VerifyCheck.Executor(check.token(), check.executorName(), check.checkId(), check.settings(),
                check.interval(), check.timeout(), check.timeoutClass(), check.pinPaths(), check.threshold(),
                check.expected(), severity)
    }

    private VerificationResult chain(List<Severity> severities, List<Verdict> verdicts) {
        def checks = (0..<severities.size()).collect {
            shell(it, severities[it])
        }
        orchestrator(new ScriptedCheckRounds(), new ScriptedCheckRounds(verdicts))
                .verify(VerifyingStages.of(checks), CONTEXT, WORKSPACE, KEY, StartStates.at('build'), null)
    }

    // Scenario: pipeline/stage-engine / An advisory failure does not stop the chain
    // Scenario: pipeline/stage-engine / Advisory failure in the middle of the chain
    // Scenario: verification/verification-hardening / Advisory infrastructure failure
    // FR6, D5: only a blocking non-pass stops the chain; the overall verdict is the blocking checks'
    def "severities #severities over verdicts #verdicts run #ran check(s) to an overall #overall"() {
        when:
        def result = chain(severities, verdicts)

        then: 'the chain ran exactly the checks before and including the first blocking non-pass'
        result.results().size() == ran

        and: 'each recorded result carries its own check\'s severity and verdict, in manifest order'
        result.results()*.severity() == severities.take(ran)
        result.results()*.verdict() == verdicts.take(ran)

        and: 'the round\'s overall verdict is decided by the blocking checks alone'
        RoundRecords.overallVerdict(result).class == overall

        where:
        severities | verdicts || ran | overall
        [B, B, B] | [PASS, FAIL, PASS] || 2 | Verdict.Fail
        [B, A, B] | [PASS, FAIL, PASS] || 3 | Verdict.Pass
        [A, B] | [FAIL, PASS] || 2 | Verdict.Pass
        [A, B] | [FAIL, FAIL] || 2 | Verdict.Fail
        [B, A] | [PASS, DOWN] || 2 | Verdict.Pass
        [B, A, B] | [PASS, DOWN, DOWN] || 3 | Verdict.CannotVerify
        [A, A] | [FAIL, DOWN] || 2 | Verdict.Pass
        [B] | [DOWN] || 1 | Verdict.CannotVerify
        [A] | [PASS] || 1 | Verdict.Pass
    }

    // FR6, D5: an advisory note is passed for control flow, so it never joins the retry feedback,
    //     while a blocking failure of the same round does
    def "the retry feedback carries the blocking failures of prior rounds and no advisory note"() {
        given: 'a recorded round with an advisory failure and a blocking failure'
        def advisory = chain([A, B], [FAIL, FAIL]).results()
        def round = AttemptRecords.of(0, AttemptRecord.Result.QUALITY_FAILURE, Instant.EPOCH, advisory,
                ExecutorUsage.none(), [], Stop.none())
        def state = StartStates.inFirstVisit(new Position.AtStage('build'), 1, [round], UsageSnapshot.EMPTY, ExecutorVersions.none())

        expect:
        RoundRecords.priorFailures(state) == [advisory[1]]
    }

    // Scenario: verification/verification-hardening / Advisory infrastructure failure
    // FR6: an advisory check that cannot verify is one WARN naming it unavailable, and the chain goes on
    def "an advisory check that cannot verify is logged unavailable once and the chain goes on"() {
        given:
        def capture = LogCaptureSupport.attach(VerifyOrchestrator)

        when:
        def result = chain([A, B], [DOWN, PASS])

        then:
        result.results().size() == 2
        def warnings = capture.list.findAll { it.level == Level.WARN }
        warnings.size() == 1
        warnings[0].formattedMessage.startsWith(OperatorEvent.ADVISORY_CHECK_UNAVAILABLE.head())
        warnings[0].formattedMessage.contains('command:./check-0')
        warnings[0].formattedMessage.contains('unreachable')

        cleanup:
        capture?.detach()
    }

    // FR6: a blocking non-judge check that cannot verify is the escalation's to report, not this line's
    def "a blocking command check that cannot verify writes no line here"() {
        given:
        def capture = LogCaptureSupport.attach(VerifyOrchestrator)

        when:
        chain([B], [DOWN])

        then:
        capture.list.findAll { it.level == Level.WARN }.isEmpty()

        cleanup:
        capture?.detach()
    }
}
