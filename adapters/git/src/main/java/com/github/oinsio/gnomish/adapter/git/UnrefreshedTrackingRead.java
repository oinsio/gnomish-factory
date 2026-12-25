package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.BranchLocation;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The display readers' word on a task branch shown from a remote-tracking ref (design D24 of
 * harden-verification-integrity): a {@code status} or {@code usage} read may show a tracking ref
 * the touchpoint fetch did not refresh — the clone's earlier copy is all there is offline, or when
 * the fetch fails while origin answers (design D13 of fix-torn-pair-read) — and says so with the
 * reason, since the pair it shows may be older than origin's. A write path never comes here: it
 * refuses such a location ({@link TaskBranchAdoption}, {@link GitTaskBranches#classifyShape}).
 *
 * <p>Implements FR20 of harden-verification-integrity; FR9, FR15 of fix-torn-pair-read.
 */
final class UnrefreshedTrackingRead {

    private static final Logger log = LoggerFactory.getLogger(UnrefreshedTrackingRead.class);

    private UnrefreshedTrackingRead() {}

    /**
     * The ref a display reader reads, after one WARN that origin was not observed. A location that
     * was observed has no ref to read and cannot be passed (design D8 of fix-torn-pair-read).
     *
     * @param taskId the task being shown
     * @param origin what the locate answered about origin
     * @return the tracking ref to read
     */
    static String shown(String taskId, BranchLocation.OriginRead.Unobserved origin) {
        return shown(taskId, origin.ref(), origin.reason());
    }

    /**
     * The same for a copy the fetch did not refresh while origin carries the branch.
     *
     * @param taskId the task being shown
     * @param origin what the locate answered about origin
     * @return the tracking ref to read
     */
    static String shown(String taskId, BranchLocation.OriginRead.Undelivered origin) {
        return shown(taskId, origin.ref(), origin.reason());
    }

    private static String shown(String taskId, String ref, UntrustedText reason) {
        log.warn(
                OperatorEvent.TRACKING_PAIR_NOT_REFRESHED.head()
                        + "the task branch is shown from a tracking ref the fetch did not refresh, so it may be"
                        + " older than origin's: taskId={}, ref={}, reason={}",
                taskId,
                ref,
                reason.forLog());
        return ref;
    }
}
