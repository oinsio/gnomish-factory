package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.app.serve.TaskEnvironmentDisposal;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The container realization of {@link TaskEnvironmentDisposal} (factory-serve
 * delta, FR11, NFR-R2): removes a box's container, guard, volume and network by their names —
 * the box's {@link BoxName} in hand, or each box of a sanitized environment key found by its stamp
 * through {@link KeptBoxes} (design D12 of harden-verification-integrity) — the
 * container counterpart to {@code WorktreeEnvironmentDisposal}, so the serve
 * cleaner disposes container environments through the same seam it disposes host
 * worktrees through, with no live environment handle in hand.
 *
 * <p>Best-effort and idempotent, exactly like the port's own {@code dispose()}
 * (which delegates here): an already-gone object, or a runtime that is itself
 * down, is a no-op rather than an error, since a repeated or racing disposal for
 * the same key is expected. This is the single home of the three-object teardown
 * for both a box's own {@code dispose()} and the aged-environment sweep.
 *
 * <p>Implements FR11, NFR-R2 of add-sandbox-core; FR9 of harden-verification-integrity.
 */
record ContainerEnvironmentDisposal(DockerCli docker) implements TaskEnvironmentDisposal {

    private static final Logger log = LoggerFactory.getLogger(ContainerEnvironmentDisposal.class);

    /**
     * @param docker the docker subprocess seam; never null
     */
    ContainerEnvironmentDisposal {}

    /**
     * Removes the objects of the box {@code name} by their names — the port's own {@code
     * dispose()} of an environment that created that box, {@link KeptBox#dispose}, and the sweep's
     * removal of a key ({@link #dispose(String)}).
     *
     * @param name the name of the box, minted at its creation; never null
     */
    void dispose(BoxName name) {
        String key = name.environmentKey();
        bestEffort(key, "remove container", DockerCommands.removeContainer(FactoryDockerLabels.containerName(name)));
        // The guard goes before the network: a network with a live endpoint cannot be removed (FR7).
        bestEffort(key, "remove guard", GuardCommands.removeGuard(name));
        bestEffort(key, "remove volume", DockerCommands.removeVolume(FactoryDockerLabels.volumeName(name)));
        bestEffort(key, "remove network", DockerCommands.removeNetwork(FactoryDockerLabels.networkName(name)));
        disposed(key);
    }

    /**
     * Removes every box of the environment key, each found by its stamp and removed by its own
     * names ({@link KeptBoxes#find} over the key alone) — the sweep holds a key, never a
     * box's name (design D12 of harden-verification-integrity). A box found with only a volume or a
     * network left (a remnant) is removed the same way. Each removed box logs its own disposal
     * anchor; a key with no box left logs none, since nothing was disposed.
     *
     * <p>The sweep's own removal (design D17 of fix-egress-denial-channel): its guards were read just
     * before, by {@code SweptGuardRead}, so each box is removed by its name here, not as a {@link
     * KeptBox} — whose disposal is the resume's settlement alone ({@link KeptBoxSettlement}, design
     * D16; {@code GuardLogReadOwnerSpec}).
     */
    @Override
    public void dispose(String environmentKey) {
        new KeptBoxes(docker)
                .find(new StampSelector(environmentKey, null)).stream()
                        .map(KeptBox::name)
                        .forEach(this::dispose);
    }

    private static void disposed(String environmentKey) {
        // FR2 of harden-logging-observability: the disposal anchor, closing the lifecycle the
        // creation anchor opened. Logged unconditionally after the steps because disposal
        // is best-effort by contract: the environment is gone as far as the factory is concerned
        // whether or not every object went with it, and any step that did not is already named on
        // its own line.
        log.info("container environment {} disposed", environmentKey);
    }

    /**
     * Runs one teardown step, swallowing its failure per the best-effort contract — but never
     * silently: FR5 of harden-logging-observability requires a degraded result to leave a trace an
     * operator can attribute. The line names both the step and the environment key, because "a
     * dispose step failed" without either is unactionable when a sweep is disposing many
     * environments at once. DEBUG, not WARN: a racing or repeated disposal for the same key is the
     * expected case, and the leftover objects are picked up by the aged-environment sweep.
     */
    private void bestEffort(String environmentKey, String step, List<String> argv) {
        try {
            docker.run(argv);
        } catch (RuntimeException e) {
            log.debug("best-effort dispose step '{}' failed for environment {}", step, environmentKey, e);
        }
    }
}
