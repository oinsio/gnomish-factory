package com.github.oinsio.gnomish.adapter.git.state

import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import java.time.Instant
import spock.lang.Specification

/**
 * The state file takes the attempt result's word from its owner (design D15 of
 * fix-untruthful-operator-reports, D11 row 6): the word {@link StateJsonMapper} writes for every
 * {@link AttemptRecord.Result} is {@code wire()}, and the reader refuses a token the owner does not
 * know with the exception and message it always threw.
 */
class StateAttemptResultWireSpec extends Specification {

    private static StateJsonDto written(AttemptRecord.Result result) {
        def record = AttemptRecords.of(0, result, Instant.parse('2026-07-18T09:00:00Z'), [],
        ExecutorUsage.none(), [], Stop.none())
        StateJsonMapper.toDto(new TaskState(new Position.AtStage('implement'), StageVisit.first(), 0, [record],
        UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0))
    }

    // FR3, D15: the state file's word is the owner's, over the whole constant set
    def "FR3: the state file writes #result as its owner's word"() {
        expect:
        written(result).attempts()[0].result() == result.wire()

        where:
        result << AttemptRecord.Result.values()
    }

    // D15: the reader keeps its exception and message for a token no result names
    def "D15: a state file whose result names no constant is refused with the unknown token"() {
        given:
        def a = written(AttemptRecord.Result.PASSED).attempts()[0]
        def unknown = new StateAttemptDto(a.taskId(), a.stage(), a.roundToken(), a.round(), 'failed',
                a.startedAt(), a.checks(), a.denials(), a.usage(), a.stop(), a.visit(), a.signal())

        when:
        StateJsonMapper.fromAttempt(unknown)

        then:
        def e = thrown(IllegalArgumentException)
        e.message == 'Unknown AttemptRecord.Result: failed'
    }
}
