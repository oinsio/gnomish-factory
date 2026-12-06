package com.github.oinsio.gnomish.domain.engine.port;

/**
 * The free-space probe of the container runtime (design D17 as amended 2026-12-02, D18 of
 * harden-verification-integrity): one reading of the free bytes and inodes of the storage a box's
 * volume would take, against the host's thresholds. The one owner of that reading: asked before
 * every box is created — the round box, the verification box, a judge or {@code program} request's
 * box — and by the runtime-disk condition's own recovery probe.
 *
 * <p>A role interface in {@code :domain} because the engine that asks it lives here and {@code
 * :domain} reaches no adapter: the container runtime's adapter implements it, specs fake it.
 *
 * <p>Implements FR14, FR15 of harden-verification-integrity.
 */
@FunctionalInterface
public interface RuntimeDiskProbe {

    /**
     * The probe of a run with no container runtime — a host run (design D17 as amended 2026-12-04):
     * every reading names no storage and requires none of it, so it is always sufficient. A value of
     * this module (a Local Default); a container run names the runtime's own probe.
     *
     * @return the probe that always reads sufficient; never null
     */
    static RuntimeDiskProbe noRuntime() {
        return () -> new DiskHeadroom(0, 0, 0, 0, new DiskThresholds(0, 0));
    }

    /**
     * Reads the runtime's free space once.
     *
     * @return the reading, carrying the thresholds it is judged by; never null
     * @throws RuntimeException when the runtime could not be asked or answered nothing readable,
     *     which is no refusal
     */
    DiskHeadroom read();
}
