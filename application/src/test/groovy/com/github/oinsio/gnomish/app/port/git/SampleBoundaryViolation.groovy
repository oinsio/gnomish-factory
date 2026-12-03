package com.github.oinsio.gnomish.app.port.git

import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * A boundary violation as the git adapter raises one, for specs of the layer that sees only its
 * port type (design D28 rule 4 of harden-verification-integrity): the sentence composed from the
 * reason's log exit, the reason carried whole.
 */
class SampleBoundaryViolation extends BoundaryViolationException {

    SampleBoundaryViolation(String taskId, UntrustedText reason) {
        super("round-boundary protocol violated for taskId \"${taskId}\": ${reason.forLog()}", reason)
    }

    /** The refusal of a merge commit origin holds above the register, as the range judgement words it. */
    static SampleBoundaryViolation mergeFromOrigin(String taskId, String commit) {
        new SampleBoundaryViolation(taskId, UntrustedText.factory(
                        "commit ${commit} has a second parent; the range was not admitted by this clone"))
    }
}
