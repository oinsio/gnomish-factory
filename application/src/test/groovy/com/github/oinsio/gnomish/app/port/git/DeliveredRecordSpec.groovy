package com.github.oinsio.gnomish.app.port.git

import com.github.oinsio.gnomish.domain.branch.BranchShape
import spock.lang.Specification

/**
 * UX2 of model-task-run-aggregate (design D3 as amended 2026-12-20): the unreadable arm of the
 * record behind a delivered tip carries the shape of a file that could not be read, and no other.
 */
class DeliveredRecordSpec extends Specification {

    def "UX2: an unreadable record carries #shape"() {
        expect:
        new DeliveredRecord.Unreadable(shape).shape() == shape

        where:
        shape << [
            new BranchShape.UnsupportedVersion('task.json', 1, 2),
            new BranchShape.Corrupt('state.json: not a document')
        ]
    }

    def "UX2: an unreadable record refuses a shape that names no unreadable file: #shape"() {
        when:
        new DeliveredRecord.Unreadable(shape)

        then:
        def refused = thrown(IllegalArgumentException)
        refused.message == "an unreadable delivered record is UnsupportedVersion or Corrupt, not ${shape.class.simpleName}".toString()

        where:
        shape << [
            new BranchShape.Delivered(),
            new BranchShape.Unknown('state without task')
        ]
    }
}
