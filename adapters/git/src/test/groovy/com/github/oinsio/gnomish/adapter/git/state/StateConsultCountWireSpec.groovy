package com.github.oinsio.gnomish.adapter.git.state

import com.fasterxml.jackson.databind.node.ObjectNode
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * The {@code state.json} root field {@code consultsUsed} (FR6, NFR-C1 of add-decision-arbiter; design
 * D12): the stage's recorded arbiter consults survive the document text; a stage no arbiter was
 * consulted in omits the field, so its document is byte-for-byte what it was before the field
 * existed, and an absent field reads as zero.
 */
class StateConsultCountWireSpec extends Specification {

    private static TaskState state(int consults) {
        def last = AttemptRecords.of(0, AttemptRecord.Result.QUALITY_FAILURE, Instant.parse('2026-12-06T10:00:00Z'), [],
        ExecutorUsage.none(), [], Stop.none())
        new TaskState(new Position.AtStage('plan'), StageVisit.first(), 1, [last], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], consults)
    }

    private static String write(TaskState state) {
        TaskStateJson.mapper().writeValueAsString(StateJsonMapper.toDto(state))
    }

    private static TaskState read(String json) {
        StateJsonMapper.fromDto(StateJsonMapper.readDto(UntrustedText.branchDocument(json)))
    }

    // NFR-C1: the count round-trips through the document text
    def "NFR-C1: a state with #consults consults reads back equal"() {
        when:
        def json = write(state(consults))

        then:
        read(json) == state(consults)
        read(json).consultsUsed() == consults
        TaskStateJson.mapper().readTree(json).get('consultsUsed').intValue() == consults

        where:
        consults << [1, 3]
    }

    // NFR-C1: no consult, no field — the document of a stage with no arbiter is unchanged
    def "NFR-C1: a state with no consult omits the field"() {
        expect:
        !TaskStateJson.mapper().readTree(write(state(0))).has('consultsUsed')
        read(write(state(0))) == state(0)
    }

    // NFR-C1: a document written before the field existed reads as a stage with no consult
    def "NFR-C1: a document without the field reads as zero consults"() {
        given:
        def tree = TaskStateJson.mapper().readTree(write(state(2))) as ObjectNode
        tree.remove('consultsUsed')

        expect:
        read(TaskStateJson.mapper().writeValueAsString(tree)).consultsUsed() == 0
    }

    // NFR-C1: a negative count on the branch is a malformed document, not a refilled budget
    def "NFR-C1: a negative count is refused on read"() {
        given:
        def tree = TaskStateJson.mapper().readTree(write(state(2))) as ObjectNode
        tree.put('consultsUsed', -1)

        when:
        read(TaskStateJson.mapper().writeValueAsString(tree))

        then:
        thrown(IllegalArgumentException)
    }
}
