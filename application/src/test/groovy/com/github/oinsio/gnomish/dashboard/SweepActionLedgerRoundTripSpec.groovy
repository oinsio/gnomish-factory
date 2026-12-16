package com.github.oinsio.gnomish.dashboard

import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepStamp
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictCategory
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.serveobservability.InstanceInfo
import com.github.oinsio.gnomish.serveobservability.LedgerTokenUsage
import com.github.oinsio.gnomish.serveobservability.ObservabilityPaths
import com.github.oinsio.gnomish.serveobservability.SweepActionLine
import com.github.oinsio.gnomish.serveobservability.json.LedgerJsonMapper
import com.github.oinsio.gnomish.testsupport.TaskOutcomeLedgerLines
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The round trip of the declared pair {@code LedgerJsonMapper} ↔ {@code SweepActionAggregator} +
 * {@code LedgerAggregator} (`manual-sync-pairs.md`) for the {@code sweepAction} line: what the real
 * mapper writes, the aggregator reads back field for field — the stamp the sweep judged included
 * (UX4 of harden-verification-integrity) — for every acting category, and the day view of
 * {@code LedgerAggregator} ignores the line by its type.
 */
class SweepActionLedgerRoundTripSpec extends Specification {

    static final LocalDate TODAY = LocalDate.parse('2026-08-06')
    static final Instant AT = Instant.parse('2026-08-06T09:00:00Z')
    static final List<SweepVerdictCategory> ACTING = SweepVerdictCategory.values().findAll {
        it in [
            SweepVerdictCategory.STOPPED_ORPHAN,
            SweepVerdictCategory.DISPOSED_AGED,
            SweepVerdictCategory.DISPOSED_RECONSTRUCTIBLE
        ]
    }
    static final List<SweepStamp> STAMPS = [
        new SweepStamp(UntrustedText.subprocess('gnomish-b-x9y8z7'), new ClaimEpoch(12)),
        new SweepStamp(UntrustedText.subprocess('gnomish-b-x9y8z7'), null),
        new SweepStamp(UntrustedText.subprocess('forged "quote"\nand a newline'), new ClaimEpoch(0)),
        SweepStamp.NONE
    ]

    @TempDir
    Path serveDir

    // Scenario: sandbox/sandbox-lifecycle / A sweep action names the stamp it judged
    def "the aggregator reads back every field the mapper wrote, the stamp included: #category with #stamp"() {
        given:
        def line = new SweepActionLine(
                new InstanceInfo('gnomish-a-ab12cd', 'host-1', '1.0.0'), AT, 'gnomish-task-9-box', 'main-box',
                'tracked', 'task-9', category, 'unowned running main-box', Duration.ofMinutes(3), stamp, null)
        write([
            new LedgerJsonMapper().serialize(line)
        ])

        when:
        def rows = new SweepActionAggregator().aggregate(serveDir, TODAY, 1).rows()

        then:
        rows == [
            new SweepActionRow(AT, 'gnomish-task-9-box', 'main-box', 'tracked', 'task-9', category,
            'unowned running main-box', 180L, stamp.instance()?.raw(), stamp.epoch()?.token())
        ]

        where:
        [category, stamp] << [ACTING, STAMPS].combinations()
    }

    def "a stamped sweepAction line changes neither the day's counts nor its tokens"() {
        given:
        def taskLine = TaskOutcomeLedgerLines.line('delivered', [claude: new LedgerTokenUsage(7, 2, 0, 0)])
        def action = new LedgerJsonMapper().serialize(new SweepActionLine(
                        new InstanceInfo('gnomish-a-ab12cd', 'host-1', '1.0.0'), AT, 'box', 'main-box', 'tracked', 'task-9',
                        SweepVerdictCategory.STOPPED_ORPHAN, 'reason', null, STAMPS[0], null))
        def aggregator = new LedgerAggregator()

        when:
        write([action, taskLine, action])
        def withActions = aggregator.aggregate(serveDir, TODAY, 1)
        write([taskLine])

        then:
        withActions == aggregator.aggregate(serveDir, TODAY, 1)
    }

    // UX4 of harden-verification-integrity: a line written before the stamp fields, or naming an
    //     unstamped object, reads as no stamp rather than being skipped; a non-numeric epoch reads
    //     as none.
    def "absent, null or malformed stamp fields read back as no stamp"() {
        given:
        write([
            '{"version":1,"type":"sweepAction","at":"2026-08-06T09:00:00Z","category":"stoppedOrphan"}',
            '{"version":1,"type":"sweepAction","at":"2026-08-06T09:00:00Z","category":"stoppedOrphan",' +
            '"stampInstance":null,"stampEpoch":null}',
            '{"version":1,"type":"sweepAction","at":"2026-08-06T09:00:00Z","category":"stoppedOrphan",' +
            '"stampInstance":"gnomish-a-ab12cd","stampEpoch":"4"}'
        ])

        when:
        def rows = new SweepActionAggregator().aggregate(serveDir, TODAY, 1).rows()

        then:
        rows*.stampInstance() == [
            'gnomish-a-ab12cd',
            null,
            null
        ]
        rows*.stampEpoch() == [null, null, null]
    }


    private void write(List<String> lines) {
        Path file = ObservabilityPaths.ledgerFile(serveDir, TODAY)
        Files.createDirectories(file.parent)
        Files.writeString(file, lines.join('\n') + '\n', StandardCharsets.UTF_8)
    }
}
