package com.github.oinsio.gnomish.app.port.check

import com.github.oinsio.gnomish.domain.engine.Denial
import com.github.oinsio.gnomish.domain.engine.DenialIdentity
import com.github.oinsio.gnomish.domain.engine.Finding
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import spock.lang.Specification

/**
 * Design D14 of fix-egress-denial-channel: the read of a check try's denials over the environment the
 * try ran in asks that environment once per read, at the read, and answers exactly what it answered.
 *
 * <p>FR14 of fix-egress-denial-channel.
 */
class TryDenialsSpec extends Specification {

    def "FR14: the read over an environment asks it once per read, never at its construction"() {
        given:
        def environment = Mock(TaskExecutionEnvironment)
        def denial = new Denial(new Finding('egress denied: x.example', 'x.example', null), new DenialIdentity('s', '1'))

        when:
        def read = TryDenials.of(environment)

        then:
        0 * environment.readDenials()

        when:
        def first = read.read()
        def second = read.read()

        then:
        2 * environment.readDenials() >>> [[denial], []]
        first == [denial]
        second == []
    }
}
