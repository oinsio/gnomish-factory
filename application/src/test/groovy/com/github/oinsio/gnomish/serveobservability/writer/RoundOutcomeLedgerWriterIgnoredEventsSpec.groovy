package com.github.oinsio.gnomish.serveobservability.writer

import com.github.oinsio.gnomish.domain.engine.EngineEvent
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.port.contract.EngineEventListenerContract
import com.github.oinsio.gnomish.serveobservability.InstanceInfo
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * {@link RoundOutcomeLedgerWriter}'s switch names every {@link EngineEvent} it ignores (task 8.2a,
 * D17 of add-decision-arbiter): an event that is no round's outcome — a consult among them — is
 * accepted and writes no {@code roundOutcome} line.
 */
class RoundOutcomeLedgerWriterIgnoredEventsSpec extends Specification implements RotatingLedgerAppenderFixture {

    static final Instant NOW = Instant.parse('2026-12-08T09:00:00Z')

    @TempDir
    Path homeDir

    // NFR-O1, D17 of add-decision-arbiter: a consult and every other non-outcome event write no ledger line
    def "a #name event is accepted and writes no roundOutcome line"() {
        given:
        def serveDir = homeDir.resolve('serve')
        def writer = new RoundOutcomeLedgerWriter(ledgerAppenderFor(serveDir, NOW),
                new InstanceInfo('gnome-1', 'host1', '1.0.0'), new VirtualClock(NOW))

        when:
        writer.onEvent(event)

        then:
        noExceptionThrown()
        !Files.exists(ledgerFileFor(serveDir, NOW))

        where:
        event << EngineEventListenerContract.everyVariant().findAll {
            !(it instanceof EngineEvent.ExecutionFinished)
        }
        name = event.getClass().simpleName
    }
}
