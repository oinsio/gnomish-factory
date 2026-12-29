package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.console.DialogConsole
import com.github.oinsio.gnomish.app.port.console.ConsoleIO
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import spock.lang.Specification

/**
 * {@link PauseContinuation}: the one place that says a {@code --decision} was not recorded, after the
 * report of the run that could not record it (design D25 of add-signal-transitions). The same over git
 * on both media is {@code RunGoneGateReplySpec}.
 */
class PauseContinuationSpec extends Specification {

    List<String> printed = []
    def console = new DialogConsole(Stub(ConsoleIO) {
        print(_) >> { String text -> printed << text }
    })

    // Scenario: cli/manual-run / A decision a mismatch at a gate did not record is named
    def "an unrecorded decision is named after the engine's own report, and the stop still leaves"() {
        given:
        def stop = new RuntimeException('parked')

        when:
        continuation(true).drive(console, {
            printed << 'report'
            throw stop
        })

        then:
        def raised = thrown(RuntimeException)
        raised.is(stop)
        printed == [
            'report',
            'The --decision was not recorded, because the pipeline no longer holds what the checkpoint rests on.'
            + ' Give it again with the resume that follows the fix.' + ConsoleIO.LINE_END
        ]
    }

    def "a recorded decision, or none, adds nothing to the output"() {
        when:
        continuation(false).drive(console, { printed << 'report' })

        then:
        printed == ['report']
    }

    private static PauseContinuation continuation(boolean unrecorded) {
        new PauseContinuation(CheckpointMechanicsFixtures.runAt(StartStates.at('build')), unrecorded)
    }
}
