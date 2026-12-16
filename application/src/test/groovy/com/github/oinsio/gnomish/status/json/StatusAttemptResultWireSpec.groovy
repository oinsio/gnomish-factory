package com.github.oinsio.gnomish.status.json

import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import java.time.Instant
import spock.lang.Specification

/**
 * The status document takes the attempt result's word from its owner (design D15 of
 * fix-untruthful-operator-reports, D11 row 6): the {@code result} {@link AttemptMapper} writes for
 * every {@link AttemptRecord.Result} is {@code wire()}, so {@code status --json} and the attempt line
 * spell one result one way.
 */
class StatusAttemptResultWireSpec extends Specification {

    // FR3, D15: the status document's word is the owner's, over the whole constant set
    def "FR3: the status document writes #result as its owner's word"() {
        given:
        def record = AttemptRecords.of(0, result, Instant.parse('2026-07-18T09:00:00Z'), [],
        ExecutorUsage.none(), [], Stop.none())

        expect:
        AttemptMapper.toDto(record).result() == result.wire()

        where:
        result << AttemptRecord.Result.values()
    }
}
