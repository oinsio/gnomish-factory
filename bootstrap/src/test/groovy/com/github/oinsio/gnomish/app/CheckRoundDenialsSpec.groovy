package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.check.TryDenials
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.domain.engine.port.PendingTurn
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.pendingkey.PendingKey
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport

/**
 * FR14, NFR-R1 of fix-egress-denial-channel (design D14): the check round is the one reader of a
 * check try's egress denials. Each try reads its binding's {@link TryDenials} after the request and
 * before the release; the denials of every try reach the engine's result, earlier tries first; a read
 * that throws is one coded line and no denial, and fails no check.
 */
class CheckRoundDenialsSpec extends CheckRoundRetrySpecBase {

    static Denial denial(String host, String event) {
        new Denial(new Finding("egress denied: ${host}".toString(), host, null), new DenialIdentity('start-1', event))
    }

    def "FR14: a try's denials reach the check's result, read before the try's environment is released"() {
        given:
        def refused = denial('pypi.org', '1')

        when:
        def result = round([passing()], null, [
            {
                -> [refused]
            } as TryDenials
        ]).execute(request())

        then:
        result.status() instanceof ExecutionResult.Completed
        result.denials() == [refused]
        steps == ['read', 'release']
    }

    def "FR14: the environment's denials come before the denials the executor reported"() {
        given:
        def refused = denial('pypi.org', '1')
        def reporting = passing()
        def answer = new com.github.oinsio.gnomish.executorcontract.ExecutorResult(
                reporting.status(), null, null, null, reporting.answer(), reporting.usage(),
                [
                    new com.github.oinsio.gnomish.executorcontract.Denial(
                            com.github.oinsio.gnomish.untrustedtext.UntrustedText.factory('reported by the executor'), null, null)
                ])

        when:
        def result = round([answer], null, [
            {
                -> [refused]
            } as TryDenials
        ]).execute(request())

        then:
        result.denials()*.finding()*.message() == [
            'egress denied: pypi.org',
            'reported by the executor'
        ]
        result.denials()[0].is(refused)
    }

    // Scenario: sandbox/execution-environment / An unreadable denial source fails no attempt and no report
    def "NFR-R1: a read that throws fails no check: the try's answer stands, no denial, one GF218 line, the box released"() {
        given:
        def logs = LogCaptureSupport.attach(com.github.oinsio.gnomish.adapter.agent.RoundDenialRead, Level.DEBUG)
        def broken = new IllegalStateException('the guard log is gone')

        when:
        def result = round([passing()], null, [
            {
                -> throw broken
            } as TryDenials
        ]).execute(request())

        then:
        result.status() instanceof ExecutionResult.Completed
        result.answer() instanceof ExecutionResult.VerdictReply
        result.denials() == []
        released == 1
        logs.list.size() == 1
        logs.list[0].level == Level.WARN
        logs.list[0].formattedMessage.startsWith(OperatorEvent.CHECK_DENIALS_UNREADABLE.head())
        logs.list[0].argumentArray.toList() == [CHECK.executorName()]
        logs.list[0].throwableProxy.message == 'the guard log is gone'

        cleanup:
        logs.detach()
    }

    def "FR14: a throwing read still releases the try's environment when the request itself threw"() {
        given:
        def binder = {
            ->
            new com.github.oinsio.gnomish.app.port.check.BoundCheck([
                start: { request ->
                    throw new IllegalArgumentException('the request broke')
                },
                poll: { request, key -> null },
                describe: { -> null }
            ] as com.github.oinsio.gnomish.executorcontract.Executor, null, {
                -> released++
            }, {
                ->
                throw new IllegalStateException('unreadable')
            } as TryDenials)
        } as CheckBinder
        def round = new CheckRound(binder, CHECK, retry, VerdictInput.IDENTIFIER_ONLY,
                new com.github.oinsio.gnomish.domain.verification.ProtectedChanges([]))
        def logs = LogCaptureSupport.attach(com.github.oinsio.gnomish.adapter.agent.RoundDenialRead, Level.WARN)
        def tryLogs = LogCaptureSupport.attach(BoundTry, Level.WARN)

        when:
        def result = round.execute(request())

        then: 'the request\'s throw is the check\'s infrastructure failure (D21), and the box is released'
        (result.status() as ExecutionResult.Failed).details().contains('the request broke')
        result.denials() == []
        released == 1
        logs.list*.formattedMessage.size() == 1
        logs.list[0].formattedMessage.startsWith(OperatorEvent.CHECK_DENIALS_UNREADABLE.head())
        tryLogs.list*.formattedMessage*.startsWith(OperatorEvent.BOUND_TRY_THREW.head()) == [true]

        cleanup:
        logs.detach()
        tryLogs.detach()
    }

    def "FR14: a read that throws an Error still releases the try's environment when the request #outcome"() {
        given:
        def binder = {
            ->
            new com.github.oinsio.gnomish.app.port.check.BoundCheck([
                start: start,
                poll: { request, key -> null },
                describe: { -> null }
            ] as com.github.oinsio.gnomish.executorcontract.Executor, null, {
                -> released++
            }, {
                ->
                throw new StackOverflowError('the read overflowed')
            } as TryDenials)
        } as CheckBinder
        def round = new CheckRound(binder, CHECK, retry, VerdictInput.IDENTIFIER_ONLY,
                new com.github.oinsio.gnomish.domain.verification.ProtectedChanges([]))

        when:
        round.execute(request())

        then:
        thrown(StackOverflowError)
        released == 1

        where:
        outcome | start
        'answered' | { request -> passing() }
        'threw' | { request ->
            throw new IllegalArgumentException('the request broke')
        }
    }

    def "FR14: a retried try keeps the earlier tries' denials, oldest first"() {
        given:
        def first = denial('pypi.org', '1')
        def second = denial('github.com', '2')
        def third = denial('npmjs.org', '3')

        when:
        def result = round([
            environment(),
            environment(),
            passing()
        ], null, [
            { -> [first] } as TryDenials,
            { -> [second, third] } as TryDenials,
            { -> [] } as TryDenials
        ]).execute(request())

        then:
        bound == 3
        result.status() instanceof ExecutionResult.Completed
        result.denials() == [first, second, third]
        steps == [
            'read',
            'release',
            'read',
            'release',
            'read',
            'release'
        ]
    }

    def "FR14: a poll of a pending check reads its one try's denials"() {
        given:
        def refused = denial('pypi.org', '1')
        def turn = new PendingTurn(new PendingKey('k-1'), PendingTurn.Origin.ISSUED)

        when:
        def result = round([passing()], null, [
            {
                -> [refused]
            } as TryDenials
        ]).poll(request(), turn)

        then:
        bound == 1
        result.denials() == [refused]
        steps == ['read', 'release']
    }

    def "FR14: a check refused ahead of its request carries no denial"() {
        when:
        def result = new RefusedCheckRound(CHECK, environment()).execute(request())

        then:
        result.denials() == []
    }
}
