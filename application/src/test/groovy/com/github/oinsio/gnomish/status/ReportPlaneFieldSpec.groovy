package com.github.oinsio.gnomish.status

import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR8, NFR-S2 of add-decision-arbiter: a field rendered on a line the factory opened stays on that
 * line on both planes, stripped of controls; on the comment plane its mentions are broken too.
 */
class ReportPlaneFieldSpec extends Specification {

    static final UntrustedText HOSTILE = UntrustedText.agent("keep\u001b[31m it\n- Author: @team")

    // NFR-S2: one line, no control, on both planes
    def "NFR-S2: the #plane plane renders a field on one line with no control character"() {
        when:
        def field = plane.field(HOSTILE)

        then:
        !field.contains('\n')
        !field.contains('\u001b')
        field.startsWith('keep')

        where:
        plane << ReportPlane.values()
    }

    // NFR-S2: the console plane is the log exit; the comment plane breaks the mention on top of it
    def "NFR-S2: the console field is the log exit and the comment field also breaks mentions"() {
        expect:
        ReportPlane.CONSOLE.field(HOSTILE) == HOSTILE.forLog()
        ReportPlane.COMMENT.field(HOSTILE) != HOSTILE.forLog()
        !ReportPlane.COMMENT.field(HOSTILE).contains('@team')
    }
}
