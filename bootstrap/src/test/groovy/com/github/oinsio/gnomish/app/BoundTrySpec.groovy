package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.agent.RoundDenialRead
import com.github.oinsio.gnomish.app.port.check.BoundCheck
import com.github.oinsio.gnomish.app.port.check.TryDenials
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.executorcontract.Executor
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import spock.lang.Specification

/**
 * FR21, NFR-R1 of fix-egress-denial-channel (design D20): {@link BoundTry} is the one owner of a try's
 * end. It runs the try's work, then reads the try's denials, then releases the environment, the read
 * and the release each in a {@code finally}; a read that throws is no denial and one GF218 line
 * naming the executor and the role, and the try's answer stands. One instance collects the denials of
 * every try of one request, oldest first. What a try that throws answers is {@link BoundTryThrowSpec}'s.
 */
class BoundTrySpec extends Specification {

    final List<String> steps = []
    final def answer = CheckRoundRetrySpecBase.passing()

    static Denial denial(String host, String event) {
        new Denial(new Finding("egress denied: ${host}".toString(), host, null), new DenialIdentity('start-1', event))
    }

    BoundCheck bound(TryDenials read) {
        new BoundCheck([
            start: { request -> null },
            poll: { request, key -> null },
            describe: { -> null }
        ] as Executor, null, {
            -> steps << 'release'
        }, {
            ->
            steps << 'read'
            read.read()
        } as TryDenials)
    }

    def "FR21: a try runs its work, then reads its denials, then releases, and answers what the work answered"() {
        given:
        def refused = denial('pypi.org', '1')
        def tries = new BoundTry('claude', Role.DECISION)

        when:
        def result = tries.run(bound({
            -> [refused]
        } as TryDenials)) { BoundCheck b ->
            steps << 'work'
            answer
        }

        then:
        result.is(answer)
        steps == ['work', 'read', 'release']
        tries.denials() == [refused]
    }

    def "FR21: the denials of every try of one request are kept, oldest try first"() {
        given:
        def first = denial('pypi.org', '1')
        def second = denial('example.com', '2')
        def tries = new BoundTry('claude', Role.DECISION)

        when:
        tries.run(bound({
            -> [first]
        } as TryDenials)) { BoundCheck b ->
            answer
        }
        tries.run(bound({
            -> [second]
        } as TryDenials)) { BoundCheck b ->
            answer
        }

        then:
        tries.denials() == [first, second]
        steps == [
            'read',
            'release',
            'read',
            'release'
        ]
    }

    def "FR21: the collected list is a copy the caller cannot change"() {
        given:
        def tries = new BoundTry('claude', Role.DECISION)
        tries.run(bound({
            -> [denial('pypi.org', '1')]
        } as TryDenials)) { BoundCheck b ->
            answer
        }

        when:
        tries.denials().clear()

        then:
        thrown(UnsupportedOperationException)
        tries.denials().size() == 1
    }

    def "NFR-R1: a read that throws fails no try: the answer stands, no denial, one GF218 line with the role, released"() {
        given:
        def logs = LogCaptureSupport.attach(RoundDenialRead, Level.DEBUG)
        def tries = new BoundTry('claude', Role.DECISION)

        when:
        def result = tries.run(bound({
            -> throw new IllegalStateException('the guard log is gone')
        } as TryDenials)) { BoundCheck b ->
            answer
        }

        then:
        result.is(answer)
        tries.denials() == []
        steps == ['read', 'release']
        logs.list.size() == 1
        logs.list[0].level == Level.WARN
        logs.list[0].formattedMessage.startsWith(OperatorEvent.CHECK_DENIALS_UNREADABLE.head())
        logs.list[0].formattedMessage.contains('role=decision executor=claude')
        logs.list[0].throwableProxy.message == 'the guard log is gone'

        cleanup:
        logs.detach()
    }

    def "FR21: a read that throws an Error still releases the environment"() {
        given:
        def tries = new BoundTry('claude', Role.VERDICT)
        def fatal = new Error('the read died')

        when:
        tries.run(bound({
            -> throw fatal
        } as TryDenials)) { BoundCheck b ->
            answer
        }

        then:
        def thrown = thrown(Error)
        thrown.is(fatal)
        steps == ['read', 'release']
    }
}
