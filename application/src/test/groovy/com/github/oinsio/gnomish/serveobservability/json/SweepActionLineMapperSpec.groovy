package com.github.oinsio.gnomish.serveobservability.json

import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepStamp
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictCategory
import com.github.oinsio.gnomish.serveobservability.InstanceInfo
import com.github.oinsio.gnomish.serveobservability.SweepActionLine
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * {@link SweepActionLineMapper}: the {@code sweepAction} ledger line names the stamp the sweep
 * judged (UX4 of harden-verification-integrity) — the instance label's value verbatim, which is
 * why the mapper is an {@code @UntrustedExit} — and stays one JSONL line whatever the label holds.
 * The line's other fields and the reference anchor are pinned by {@link LedgerJsonMapperSpec}. Its
 * {@code guardDenials} count (NFR-O3, NFR-S4 of fix-egress-denial-channel) is written when the
 * removal read a guard and is absent otherwise.
 */
class SweepActionLineMapperSpec extends Specification {

    def mapper = new LedgerJsonMapper()

    // Scenario: sandbox/sandbox-lifecycle / A sweep action names the stamp it judged
    // UX4 of harden-verification-integrity: the ledger line names the instance and the claim epoch
    //     the object was stamped with — the label's value verbatim, never the writing process's
    //     instance block — and an object stamped with neither writes explicit nulls.
    def "sweepAction names the stamp it judged, and explicit nulls for an unstamped object"() {
        given:
        def stamped = LedgerJsonMapperSpec.sweepActionLine()

        expect:
        mapper.serialize(stamped).contains('"stampInstance":"gnomish-factory-ab12cd","stampEpoch":3')
        SweepActionLineMapper.toDto(stamped).instance().instanceId() == stamped.instance().instanceId()
        stamped.instance().instanceId() != 'gnomish-factory-ab12cd'

        and:
        mapper.serialize(LedgerJsonMapperSpec.sweepActionLineWithoutAge())
                .endsWith('"stampInstance":null,"stampEpoch":null}')
    }

    // UX4 of harden-verification-integrity: a forged label stays one ledger line, read back verbatim.
    def "a stamped instance carrying a newline and a quote is escaped, never split across lines"() {
        given:
        def label = 'evil"\n{"type":"x"}'
        def forged = new SweepActionLine(
                new InstanceInfo('gnomish-factory-x7k2q1', 'worker-1.internal', '0.1.0-SNAPSHOT'),
                Instant.parse('2026-08-02T21:00:00Z'), 'box', 'main-box', 'tracked', 'task-99',
                SweepVerdictCategory.STOPPED_ORPHAN, 'reason', null,
                new SweepStamp(UntrustedText.subprocess(label), null), null)

        when:
        def json = mapper.serialize(forged)

        then:
        !json.contains('\n')
        LedgerJson.mapper().readTree(json).path('stampInstance').asText() == label
    }

    // Scenario: observability/serve-observability / A removal that found denials carries their count
    // NFR-O3, NFR-S4 of fix-egress-denial-channel: the count, a number, and no field that could carry a host
    def "a removal that read a guard writes its denial count"() {
        when:
        def json = mapper.serialize(withGuardDenials(2))

        then:
        json.endsWith('"stampEpoch":3,"guardDenials":2}')
        LedgerJson.mapper().readTree(json).path('guardDenials').isInt()
    }

    // Scenario: observability/serve-observability / A removal that read no guard carries no count
    // NFR-O3 of fix-egress-denial-channel: the field is absent, not null, so the line reads like one
    //     written before the field existed
    def "a removal that read no guard writes no count at all"() {
        when:
        def json = mapper.serialize(withGuardDenials(null))

        then:
        !json.contains('guardDenials')
        json == mapper.serialize(LedgerJsonMapperSpec.sweepActionWith(SweepVerdictCategory.DISPOSED_RECONSTRUCTIBLE))
    }

    /** The reference sweep action line, a disposal, with the count of denials its guard held. */
    static SweepActionLine withGuardDenials(Integer guardDenials) {
        def line = LedgerJsonMapperSpec.sweepActionWith(SweepVerdictCategory.DISPOSED_RECONSTRUCTIBLE)
        new SweepActionLine(line.instance(), line.at(), line.objectName(), line.role(), line.mode(), line.taskKey(),
                line.category(), line.reason(), line.age(), line.stamp(), guardDenials)
    }
}
