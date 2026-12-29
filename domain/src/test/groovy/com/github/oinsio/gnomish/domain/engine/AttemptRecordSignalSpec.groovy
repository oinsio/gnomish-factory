package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.pipeline.Signal
import java.time.Instant
import spock.lang.Specification

/**
 * AttemptRecord's {@code signal} component: the signal rides the record of a round that passed, and of
 * no other round. Implements FR5, FR6 of add-signal-transitions (design D5, D7).
 */
class AttemptRecordSignalSpec extends Specification {

    static final Signal NEEDS_REVISION = new Signal('needs-revision')

    static AttemptRecord round(AttemptRecord.Result result) {
        AttemptRecords.of(0, result, Instant.EPOCH, [], ExecutorUsage.none(), [], Stop.none())
    }

    def "FR5: a passed round carries its signal, and stamping its visit keeps it"() {
        given:
        def signalling = AttemptRecords.signalling(round(AttemptRecord.Result.PASSED), NEEDS_REVISION)

        expect:
        signalling.signal() == Optional.of(NEEDS_REVISION)
        signalling.inVisit(3).signal() == Optional.of(NEEDS_REVISION)
        signalling != round(AttemptRecord.Result.PASSED)
    }

    def "FR5: a round of any result may carry no signal"() {
        expect:
        round(result).signal() == Optional.empty()

        where:
        result << AttemptRecord.Result.values().toList()
    }

    def "FR5: a round that ended #result refuses a signal, which nobody may follow"() {
        when:
        AttemptRecords.signalling(round(result), NEEDS_REVISION)

        then:
        def refused = thrown(IllegalArgumentException)
        refused.message == "AttemptRecord.signal belongs to a passed round, not to result ${result}"

        where:
        result << AttemptRecord.Result.values().toList() - AttemptRecord.Result.PASSED
    }
}
