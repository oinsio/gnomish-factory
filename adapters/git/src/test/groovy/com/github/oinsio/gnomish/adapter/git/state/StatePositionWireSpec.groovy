package com.github.oinsio.gnomish.adapter.git.state

import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * The {@code state.json} position vocabulary: every {@link Position} variant survives the write and
 * the read through the JSON document, iterated over the sealed type's permitted subclasses so a new
 * variant mapped on one side only fails here (testing.md, "Every wire vocabulary has a round-trip
 * spec"); the gate's token is {@code awaitingApproval} with its {@code stage}, version 1.
 *
 * <p>FR10 of make-checkpoint-gate-durable (design D5); the state end of the position-token pair
 * with the status document's {@code StatusPositionWireSpec} (design D11 of model-task-run-aggregate).
 */
class StatePositionWireSpec extends Specification {

    private static final Map<Class, Position> SAMPLES = [
        (Position.AtStage) : new Position.AtStage('implement'),
        (Position.AwaitingApproval): new Position.AwaitingApproval('release'),
        (Position.PipelineEnd) : new Position.PipelineEnd(),
    ]

    private static String write(Position position) {
        TaskStateJson.mapper().writeValueAsString(
                StateJsonMapper.toDto(new TaskState(position, StageVisit.first(), 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)))
    }

    // FR10: no hand-listed subset — every permitted subclass has a sample and comes back equal
    // Scenario: git/git-task-persistence / Every position and stop variant round-trips
    def "the #variant.simpleName position survives the state.json write and read"() {
        given:
        def position = SAMPLES[variant]

        when:
        def read = StateJsonMapper.fromDto(StateJsonMapper.readDto(UntrustedText.branchDocument(write(position))))

        then:
        position != null
        read.position() == position

        where:
        variant << (Position.getPermittedSubclasses() as List)
    }

    // D11 of model-task-run-aggregate: the state end of the position-token pair with the status
    //     document (StatusPositionWireSpec pins the same words); a persisted word is never renamed
    def "the #variant.simpleName position is written as the #token token"() {
        when:
        def json = TaskStateJson.mapper().readTree(write(SAMPLES[variant]))

        then:
        json.get('position').get('type').asText() == token

        where:
        variant << (Position.getPermittedSubclasses() as List)
        token = TOKENS[variant]
    }

    private static final Map<Class, String> TOKENS = [
        (Position.AtStage) : 'atStage',
        (Position.AwaitingApproval): 'awaitingApproval',
        (Position.PipelineEnd) : 'pipelineEnd',
    ]

    // FR10, D5: the gate is its own token carrying the stage, in a document of the one version, 2
    //     (FR4 of model-task-run-aggregate)
    def "a gate is written as awaitingApproval with its stage, at version 2"() {
        when:
        def json = TaskStateJson.mapper().readTree(write(new Position.AwaitingApproval('release')))

        then:
        json.get('version').asInt() == 2
        json.get('position').get('type').asText() == 'awaitingApproval'
        json.get('position').get('stage').asText() == 'release'
    }
}
