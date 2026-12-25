package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.io.Serial;

/**
 * Thrown when origin carries the task branch and the fetch did not deliver it on any attempt ({@link
 * BranchLocation.Undelivered}, {@link BranchLocation.OriginRead.Undelivered}), to a caller that decides
 * on the branch or that has no earlier copy to show.
 *
 * <p>Sibling of {@link BranchLocationUnavailableException}, which means that origin did not answer. Origin
 * answered here, so this is no outage: the daemon's outage condition stays closed, and a claimed take
 * ends through its crash-abort protocol, which counts the attempt and parks the task when the failure
 * persists. The usual cause is in the clone, such as a ref that names an object the clone does not hold,
 * and only a person can repair that.
 *
 * <p>Implements FR15 of fix-torn-pair-read.
 */
public final class BranchUndeliveredException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * The reason quotes git's stderr, so it arrives as a carrier and leaves it here through the log exit
     * {@link UntrustedText#forLog()}, as in {@link BranchLocationUnavailableException}.
     *
     * @param taskId the task whose branch was not delivered; never blank
     * @param reason what the fetch reported, from the location's {@code Undelivered} member
     */
    public BranchUndeliveredException(String taskId, UntrustedText reason) {
        super("the task branch for " + taskId + " was not delivered to this clone: " + reason.forLog()
                + "; stopping instead of deciding on a branch that was not read");
    }
}
