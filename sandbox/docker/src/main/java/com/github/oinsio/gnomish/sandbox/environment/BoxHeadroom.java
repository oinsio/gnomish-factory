package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.app.sandboxlifecycle.LeftoverReclaim;
import com.github.oinsio.gnomish.domain.engine.port.DiskThresholds;
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskProbe;
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskRefusedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The free-space ask every box creation makes before its first object (design D17 as amended, D18
 * of harden-verification-integrity; FR14): the runtime is read through the {@link
 * DockerRuntimeDiskProbe}; under the host's thresholds the run's own unowned leftovers are disposed
 * through the sweep's matrix and the runtime is read again; still under, the creation is refused
 * with the {@link RuntimeDiskRefusedException}, the typed operator precondition the run ends on.
 *
 * <p>Held by the {@link BoxEquipment}: the thresholds are the installation's, the reclaim is the
 * run's, handed over by {@link ContainerEnvironmentFactory#forTask}.
 *
 * <p>Implements FR14 of harden-verification-integrity.
 *
 * @param thresholds the host's free-space thresholds; never null
 * @param reclaim the run's disposal of its own unowned leftovers; never null
 */
record BoxHeadroom(DiskThresholds thresholds, LeftoverReclaim reclaim) {

    private static final Logger log = LoggerFactory.getLogger(BoxHeadroom.class);

    /** This headroom with {@code runs} as its reclaim. */
    BoxHeadroom reclaimingThrough(LeftoverReclaim runs) {
        return new BoxHeadroom(thresholds, runs);
    }

    /**
     * Asks the runtime for room for a box of {@code image}, the probe stamped {@code stamp}.
     *
     * @throws RuntimeDiskRefusedException when the room stays under the thresholds after the reclaim
     * @throws DockerUnavailableException when the runtime could not run the probe at all
     */
    void require(DockerCli docker, String image, BoxStamp stamp) {
        RuntimeDiskProbe probe = new DockerRuntimeDiskProbe(docker, image, stamp, thresholds);
        if (probe.read().sufficient()) {
            return;
        }
        try {
            reclaim.reclaim();
        } catch (RuntimeException e) {
            // The second reading decides; a refusal that follows names the space the failed pass left.
            log.info("runtime free space under the thresholds; the leftover reclaim did not run", e);
        }
        probe.read().require();
    }
}
