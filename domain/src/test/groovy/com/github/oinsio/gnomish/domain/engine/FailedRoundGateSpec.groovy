package com.github.oinsio.gnomish.domain.engine

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.port.DiskHeadroom
import com.github.oinsio.gnomish.domain.engine.port.DiskThresholds
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskProbe
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskRefusedException
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import java.time.Instant
import spock.lang.Specification

/**
 * FR15 of harden-verification-integrity, design D17 as amended 2026-12-04: the failed-round gate,
 * on outcomes built directly — every shape of a round's outcome, the advisory non-pass under an
 * overall pass among them (a shape the verify chain reaches with the advisory severity of task 9.1,
 * which the gate already asks about) — against a probe reading enough room, too little, and nothing
 * readable. The engine-level matrix, with what is committed, is {@code FailedRoundDiskGateSpec}.
 */
class FailedRoundGateSpec extends Specification {

    static final AttemptKey KEY = new AttemptKey('T-1', 'build', 0)
    static final DiskHeadroom ROOM = new DiskHeadroom(900, 1000, 900, 1000, DiskThresholds.DEFAULTS)
    static final DiskHeadroom FULL = new DiskHeadroom(10, 1000, 900, 1000, DiskThresholds.DEFAULTS)

    static final Verdict PASS = new Verdict.Pass(null, [])
    static final Verdict FAIL = new Verdict.Fail([])
    static final Verdict CANNOT = new Verdict.CannotVerify(UntrustedText.factory('down'), UntrustedText.factory(''))

    static CheckResult check(int index, Verdict verdict) {
        new CheckResult(new CheckRef(index, UntrustedText.factory('check')), verdict, Duration.ZERO, Severity.BLOCKING, [])
    }

    static AttemptRecord record(List<CheckResult> checks, Stop stop = Stop.none(),
            AttemptRecord.Result result = AttemptRecord.Result.PASSED) {
        AttemptRecords.of(0, result, Instant.EPOCH, checks, ExecutorUsage.none(), [], stop)
    }

    static RoundOutcome judged(Verdict verdict, List<CheckResult> checks) {
        new RoundOutcome.Judged(KEY, record(checks), verdict, new ToolTrace(KEY, []), Optional.empty())
    }

    static RoundOutcome stopped(Stop stop) {
        def result = stop instanceof Stop.BudgetExhausted
                ? AttemptRecord.Result.BUDGET_EXHAUSTED
                : AttemptRecord.Result.DECISION_NEEDED
        new RoundOutcome.Stopped(KEY, record([], stop, result), new ToolTrace(KEY, []))
    }

    static RoundOutcome unrecorded(boolean failed) {
        new RoundOutcome.Unrecorded(KEY, new AttemptAccounting.Escalate(
                        new EscalationReport.CannotExecute(UntrustedText.factory('reason'), []), failed))
    }

    int reads = 0

    RuntimeDiskProbe probe(DiskHeadroom reading) { {

            ->
            reads++
            reading
        } as RuntimeDiskProbe
    }

    def "FR15: #shape is #judgement"() {
        expect:
        FailedRoundGate.failed(outcome) == failed

        where:
        shape | outcome | failed
        'a check that failed' | judged(FAIL, [check(0, FAIL)]) | true
        'a check that could not verify' | judged(CANNOT, [check(0, CANNOT)]) | true
        'an executor quality failure, no chain run' | judged(FAIL, []) | true
        'an advisory non-pass under an overall pass' | judged(PASS, [
            check(0, FAIL),
            check(1, PASS)
        ]) | true
        'an advisory cannot-verify under an overall pass' | judged(PASS, [
            check(0, CANNOT),
            check(1, PASS)
        ]) | true
        'a pass of every check' | judged(PASS, [
            check(0, PASS),
            check(1, PASS)
        ]) | false
        'a pass with no check' | judged(PASS, []) | false
        'an executor limit failure' | stopped(new Stop.BudgetExhausted(UntrustedText.factory('20 turns'))) | true
        'a question' | stopped(new Stop.DecisionNeeded(UntrustedText.agent('which?'), ConsultOptions.ofGnome([]))) | false
        'an executor infrastructure failure, reported or thrown' | unrecorded(true) | true
        'a pending no one can poll' | unrecorded(false) | false
        judgement = failed ? 'a failed result' : 'no failed result'
    }

    def "FR15: a failed round asks the probe once and passes with room"() {
        when:
        new FailedRoundGate(probe(ROOM)).admit(judged(FAIL, [check(0, FAIL)]))

        then:
        reads == 1
        noExceptionThrown()
    }

    def "FR15: a failed round under the thresholds is refused with the reading taken"() {
        when:
        new FailedRoundGate(probe(FULL)).admit(unrecorded(true))

        then:
        reads == 1
        def refused = thrown(RuntimeDiskRefusedException)
        refused.headroom() == FULL
    }

    def "FR15: a round with no failed result asks nothing, even under the thresholds"() {
        when:
        new FailedRoundGate(probe(FULL)).admit(outcome)

        then:
        reads == 0
        noExceptionThrown()

        where:
        outcome << [
            judged(PASS, [check(0, PASS)]),
            stopped(new Stop.DecisionNeeded(UntrustedText.agent('which?'), ConsultOptions.ofGnome([]))),
            unrecorded(false)
        ]
    }

    def "FR15: a probe that cannot be read leaves the round as it is, with one WARN naming the round"() {
        given:
        def unread = new IllegalStateException('docker answered nothing')
        def logs = LogCaptureSupport.attach(RoundFailures, Level.DEBUG)

        when:
        new FailedRoundGate({
            ->
            reads++
            throw unread
        } as RuntimeDiskProbe).admit(judged(FAIL, [check(0, FAIL)]))

        then:
        noExceptionThrown()
        reads == 1
        logs.list.size() == 1
        with(logs.list[0]) {
            level == Level.WARN
            formattedMessage.startsWith(OperatorEvent.FAILED_ROUND_DISK_PROBE_UNREAD.head())
            formattedMessage.contains(KEY.toString())
            throwableProxy.message == 'docker answered nothing'
        }

        cleanup:
        logs?.detach()
    }

    def "FR15: the probe of a run with no runtime always reads sufficient"() {
        expect:
        RuntimeDiskProbe.noRuntime().read().sufficient()
    }
}
