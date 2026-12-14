package com.github.oinsio.gnomish.adapter.agent

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.check.TryDenials
import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import spock.lang.Specification

/**
 * FR14, NFR-R1 of fix-egress-denial-channel (design D14): the best-effort read of one check try's
 * denials, which the check round asks through {@link RoundDenialRead#ofCheckTry} — the try's denials
 * as its binding read them, or none and one {@code GF218} line naming the executor and the role when
 * the read throws (D20).
 */
class CheckTryDenialReadSpec extends Specification {

    def "FR14: a check try's denials are returned as the binding read them"() {
        given:
        def denial = new Denial(new Finding('egress denied: pypi.org', 'pypi.org', null), new DenialIdentity('start-1', '1'))
        def logs = LogCaptureSupport.attach(RoundDenialRead, Level.DEBUG)

        when:
        def read = RoundDenialRead.ofCheckTry({
            -> [denial]
        } as TryDenials, 'shell', Role.VERDICT)

        then:
        read == [denial]
        logs.list.empty

        cleanup:
        logs.detach()
    }

    def "NFR-R1: a throwing read of a try is no denial and one GF218 WARN naming the executor and the #role.wire() role, with the cause"() {
        given:
        def logs = LogCaptureSupport.attach(RoundDenialRead, Level.DEBUG)

        when:
        def read = RoundDenialRead.ofCheckTry({
            -> throw new IllegalStateException('the guard log is gone')
        } as TryDenials, 'shell', role)

        then:
        read == []
        logs.list.size() == 1
        logs.list[0].level == Level.WARN
        logs.list[0].formattedMessage.startsWith(OperatorEvent.CHECK_DENIALS_UNREADABLE.head())
        logs.list[0].argumentArray.toList() == ['shell']
        logs.list[0].formattedMessage.contains("role=${role.wire()} executor=shell")
        logs.list[0].throwableProxy.message == 'the guard log is gone'

        cleanup:
        logs.detach()

        where:
        role << [Role.VERDICT, Role.DECISION]
    }
}
