package com.github.oinsio.gnomish.testfixtures.logging

import org.slf4j.LoggerFactory
import spock.lang.Specification

/**
 * {@link LogCaptureSupport} while another thread writes to the captured logger. A capture of a whole
 * package sees the lines of every thread of the JVM, a daemon loop another spec started included, so
 * a line may arrive while the spec reads what was captured.
 */
class LogCaptureSupportSpec extends Specification {

    private static final String LOGGER = 'gnomish.test.log-capture'

    def "a line another thread logs while the captured lines are being read breaks no read and is captured"() {
        given:
        def log = LoggerFactory.getLogger(LOGGER)
        def logs = LogCaptureSupport.attach(LOGGER)
        log.info('first')
        log.info('second')

        when: 'the other thread writes between two steps of the read, an order the spec makes itself'
        def read = logs.list.collect {
            Thread.ofVirtual().start { log.info('from elsewhere') }.join()
            it.formattedMessage
        }

        then: 'the read sees the lines captured when it began'
        read == ['first', 'second']

        and: 'the later lines are kept'
        logs.list*.formattedMessage == [
            'first',
            'second',
            'from elsewhere',
            'from elsewhere'
        ]

        cleanup:
        logs?.detach()
    }
}
