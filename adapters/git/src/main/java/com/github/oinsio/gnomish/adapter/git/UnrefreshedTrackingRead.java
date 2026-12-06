package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.app.port.git.BranchLocation;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The display readers' word on a task branch shown from a remote-tracking ref (design D24 of
 * harden-verification-integrity): a {@code status} or {@code usage} read may show a tracking ref
 * the touchpoint fetch could not refresh — the clone's earlier copy is all there is offline — and
 * says so, since the pair it shows may be older than origin's. A write path never comes here: it
 * refuses an unobserved location ({@link TaskBranchAdoption}, {@link GitTaskBranches#classifyShape}).
 *
 * <p>Implements FR20 of harden-verification-integrity.
 */
final class UnrefreshedTrackingRead {

    private static final Logger log = LoggerFactory.getLogger(UnrefreshedTrackingRead.class);

    private UnrefreshedTrackingRead() {}

    /**
     * The ref a display reader reads, after one WARN when origin was not observed.
     *
     * @param taskId the task being shown
     * @param tracking the location the locate answered
     * @return the tracking ref to read
     */
    static String shown(String taskId, BranchLocation.RemoteTracking tracking) {
        if (tracking.origin() instanceof BranchLocation.OriginRead.Unobserved(var why)) {
            log.warn(
                    OperatorEvent.TRACKING_PAIR_NOT_REFRESHED.head()
                            + "the task branch is shown from a tracking ref origin did not refresh, so it may be older"
                            + " than origin's: taskId={}, ref={}, reason={}",
                    taskId,
                    tracking.ref(),
                    why.forLog());
        }
        return tracking.ref();
    }
}
