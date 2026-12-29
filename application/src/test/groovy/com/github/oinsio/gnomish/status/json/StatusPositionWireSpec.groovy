package com.github.oinsio.gnomish.status.json

import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.status.LawReadings
import com.github.oinsio.gnomish.status.StatusReport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * The status document's position vocabulary, the status end of the position-token pair with the
 * state file's {@code StateJsonMapper} (design D11 of model-task-run-aggregate;
 * {@code docs/sync-pair-registry.md}): every {@link Position} variant is written with its pinned
 * {@code type} token and its stage, and the written {@code position} section reads back through
 * {@link PositionDto}'s subtype table to the DTO the mapper built. The variants are iterated over the
 * sealed type's permitted subclasses, so a new variant with no pinned token fails here. The tokens
 * are the words {@code StatePositionWireSpec} pins for {@code state.json}; the status document is a
 * published contract ({@code status-report} v1), so a token here is never renamed.
 */
class StatusPositionWireSpec extends Specification {

    /** The variant's sample, its {@code type} token and its {@code stage} (null: none written). */
    private static final Map<Class, List> SAMPLES = [
        (Position.AtStage) : [
            new Position.AtStage('implement'),
            'atStage',
            'implement'
        ],
        (Position.AwaitingApproval): [
            new Position.AwaitingApproval('release'),
            'awaitingApproval',
            'release'
        ],
        (Position.PipelineEnd) : [
            new Position.PipelineEnd(),
            'pipelineEnd',
            null
        ],
    ]

    private final StatusReportJsonMapper mapper = new StatusReportJsonMapper()

    private static StatusReport report(Position position) {
        def context = new TaskContext('task-1', UntrustedText.tracker('Title'), UntrustedText.tracker('Body'), [])
        StatusReport.build(context, StartStates.inFirstVisit(position, 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none()), LawReadings.NOT_READ, null, null, [])
    }

    // D11: no hand-listed subset — every permitted subclass has a pinned token, written and read back
    def "the #variant.simpleName position is written as its pinned token and reads back"() {
        given:
        def sample = SAMPLES[variant]

        when:
        def report = report(sample[0] as Position)
        def section = StatusJson.mapper().readTree(mapper.serialize(report)).get('position')

        then:
        sample != null
        section.get('type').asText() == sample[1]
        (section.has('stage') ? section.get('stage').asText() : null) == sample[2]
        StatusJson.mapper().treeToValue(section, PositionDto) == mapper.toDto(report).position()

        where:
        variant << (Position.getPermittedSubclasses() as List)
    }
}
