package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.domain.engine.port.DiskHeadroom;
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskProbe;

/**
 * The free-space probe of one task's run (design D17 as amended 2026-12-04 of
 * harden-verification-integrity), the one the engine's failed-round gate asks once a round ended
 * with a failed result: the Docker adapter's probe on the installation's sandbox image, judged
 * against the host's thresholds, its probe container stamped as the run's round box's probe is
 * stamped at a creation — the task key, role {@code probe}, the run's ownership — so a leftover
 * one is the sweep's like any other object of the run. It only reads; the reclaim belongs to the
 * next box creation ({@link BoxHeadroom}). Everything is read when the probe runs, so the stamp
 * of a {@code tracked} run takes the epoch the tenure book holds then.
 *
 * <p>Implements FR15 of harden-verification-integrity.
 */
final class RunDiskProbe implements RuntimeDiskProbe {

    private final BoxEquipment equipment;
    private final RunOwnership ownership;
    private final String taskKey;

    /**
     * @param equipment the installation's box equipment: the docker seam, the image, the suffixes
     *     and the thresholds; never null
     * @param ownership whose the run's objects are, asked for the probe's stamp; never null
     * @param taskKey the sanitized task key the run's round box is named from; never blank
     */
    RunDiskProbe(BoxEquipment equipment, RunOwnership ownership, String taskKey) {
        this.equipment = equipment;
        this.ownership = ownership;
        this.taskKey = taskKey;
    }

    @Override
    public DiskHeadroom read() {
        BoxName round =
                new BoxName(taskKey, ObjectRole.MAIN_BOX, equipment.suffixes().next());
        return new DockerRuntimeDiskProbe(
                        equipment.docker(),
                        equipment.containerSettings().image(),
                        ownership.stampFor(round, ObjectRole.PROBE),
                        equipment.headroom().thresholds())
                .read();
    }
}
