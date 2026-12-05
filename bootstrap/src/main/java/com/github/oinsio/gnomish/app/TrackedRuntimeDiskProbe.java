package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.FactoryProperties;
import com.github.oinsio.gnomish.domain.engine.port.DiskHeadroom;
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskProbe;
import com.github.oinsio.gnomish.sandbox.SandboxProperties;
import com.github.oinsio.gnomish.sandbox.environment.DockerRuntimeDiskProbe;
import java.util.Objects;

/**
 * The {@link RuntimeDiskProbe} the runtime-disk daemon condition probes with (design D17 of
 * harden-verification-integrity): the Docker adapter's probe asked for no task, on the configured
 * sandbox image, stamped as the readiness probe — role {@code probe} and the process's instance, no
 * epoch (design D14 as amended) — through the one stamp {@link TrackedImageReadiness} resolves, and
 * judged against the host's {@code factory.sandbox.runtime-free-*-percent} thresholds. Everything is read when the
 * probe runs, never at construction: the project exists only once the loader resolved one.
 *
 * <p>Implements FR14 of harden-verification-integrity.
 */
final class TrackedRuntimeDiskProbe implements RuntimeDiskProbe {

    private final TrackedImageReadiness stamps;
    private final SandboxProperties sandbox;
    private final FactoryProperties factory;

    /**
     * @param stamps the readiness probe's stamp owner; never null
     * @param sandbox the operator sandbox config, read for the image and the thresholds; never null
     * @param factory the installation config, read for the docker command bound; never null
     */
    TrackedRuntimeDiskProbe(TrackedImageReadiness stamps, SandboxProperties sandbox, FactoryProperties factory) {
        this.stamps = stamps;
        this.sandbox = sandbox;
        this.factory = factory;
    }

    @Override
    public DiskHeadroom read() {
        String image = Objects.requireNonNull(sandbox.image(), "factory.sandbox.image");
        return new DockerRuntimeDiskProbe(
                        factory.dockerCommandTimeout(), image, stamps.ownership(), sandbox.diskThresholds())
                .read();
    }
}
