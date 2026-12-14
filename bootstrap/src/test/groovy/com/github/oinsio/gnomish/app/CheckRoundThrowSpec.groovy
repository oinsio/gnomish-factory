package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.check.BoundCheck
import com.github.oinsio.gnomish.app.port.check.TryDenials
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.port.PendingTurn
import com.github.oinsio.gnomish.domain.verification.ProtectedChanges
import com.github.oinsio.gnomish.executorcontract.Executor
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.pendingkey.PendingKey
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport

/**
 * FR23, NFR-R1 of fix-egress-denial-channel (design D21): a check's request, or its poll, that throws
 * after its box was bound, and a box whose release throws, end as the check's infrastructure failure
 * that carries the try's denials, through the one owner of a try's end; the run's retry owner does not
 * issue the request again. A throw of the bind itself comes before any environment and propagates.
 */
class CheckRoundThrowSpec extends CheckRoundRetrySpecBase {

    static final Denial REFUSED = new Denial(new Finding('egress denied: pypi.org', 'pypi.org', null), new DenialIdentity('start-1', '1'))

    final def logs = LogCaptureSupport.attach(BoundTry, Level.DEBUG)

    def cleanup() {
        logs.detach()
    }

    /** A round whose every try binds an executor answering {@code answer}, a box refused {@link #REFUSED}. */
    CheckRound throwing(Closure answer, Closure release = {}) {
        def binder = {
            ->
            bound++
            new BoundCheck([
                start: answer,
                poll: { request, key -> answer.call(request) },
                describe: { -> null }
            ] as Executor, null, {
                ->
                released++
                steps << 'release'
                release.call()
            }, {
                ->
                steps << 'read'
                [REFUSED]
            } as TryDenials)
        } as CheckBinder
        new CheckRound(binder, CHECK, retry, VerdictInput.IDENTIFIER_ONLY, new ProtectedChanges([]))
    }

    private static void cannotVerify(ExecutionResult result, String cause) {
        def failed = result.status() as ExecutionResult.Failed
        assert failed.failureClass() == ExecutionResult.FailureClass.INFRASTRUCTURE
        assert failed.reason().forLog().startsWith('no-result: ')
        assert failed.details().contains(cause)
        assert result.denials() == [REFUSED]
    }

    // Scenario: sandbox/sandbox-egress / A check whose request threw keeps its try's denials
    def "FR23: a check whose request threw after a denial is an infrastructure failure carrying the denial, issued once, with one GF219 line"() {
        when:
        def result = throwing({ request ->
            throw new IllegalArgumentException('the request broke')
        }).execute(request())

        then:
        cannotVerify(result, 'the request broke')
        steps == ['read', 'release']

        and: 'the run\'s retry owner, given the converted answer, does not issue the request again'
        bound == 1
        sleeper.slept.isEmpty()

        and:
        logs.list.size() == 1
        logs.list[0].level == Level.ERROR
        logs.list[0].formattedMessage.startsWith(OperatorEvent.BOUND_TRY_THREW.head())
        logs.list[0].formattedMessage.contains("role=verdict executor=${CHECK.executorName()}")
        logs.list[0].throwableProxy.message == 'the request broke'
    }

    // Scenario: sandbox/sandbox-egress / A pending check whose poll threw keeps its denials
    def "FR23: a pending check whose poll threw after a denial is an infrastructure failure carrying the denial"() {
        when:
        def result = throwing({ request ->
            throw new IllegalStateException('the poll broke')
        }).poll(request(), new PendingTurn(new PendingKey('k-1'), PendingTurn.Origin.ISSUED))

        then:
        cannotVerify(result, 'the poll broke')
        bound == 1
        released == 1
    }

    // Scenario: sandbox/sandbox-egress / A release that throws keeps the try's denials
    def "FR23: a check that answered after a denial and whose box's release threw is an infrastructure failure carrying the denial"() {
        when:
        def result = throwing({ request -> passing() }, {
            throw new IllegalStateException('the box would not go')
        }).execute(request())

        then:
        cannotVerify(result, 'the box would not go')
        bound == 1
        sleeper.slept.isEmpty()
    }

    def "FR23: a throw of the bind comes before any environment and propagates, with nothing read or released"() {
        given:
        def round = new CheckRound({
            -> throw new IllegalStateException('the binding broke')
        } as CheckBinder, CHECK, retry, VerdictInput.IDENTIFIER_ONLY, new ProtectedChanges([]))

        when:
        round.execute(request())

        then:
        def thrown = thrown(IllegalStateException)
        thrown.message == 'the binding broke'
        steps.isEmpty()
        logs.list.isEmpty()
    }
}
