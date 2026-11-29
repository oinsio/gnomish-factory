package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.app.serve.TaskEnvironmentDisposal;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The container realization of {@link TaskEnvironmentDisposal} (factory-serve
 * delta, FR11, NFR-R2): removes a box's container, guard, volume and network — by their names
 * when the box's {@link BoxName} is in hand, by the factory and task labels when only the
 * sanitized environment key is (design D12 of harden-verification-integrity) — the
 * container counterpart to {@code WorktreeEnvironmentDisposal}, so the serve
 * cleaner disposes container environments through the same seam it disposes host
 * worktrees through, with no live environment handle in hand.
 *
 * <p>Best-effort and idempotent, exactly like the port's own {@code dispose()}
 * (which delegates here): an already-gone object, or a runtime that is itself
 * down, is a no-op rather than an error, since a repeated or racing disposal for
 * the same key is expected. This is the single home of the three-object teardown
 * for both the between-segment {@code dispose()} and the aged-environment sweep.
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
     * dispose()} of an environment that created, or adopted, that box.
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
     * Removes every object of the environment key, found by its labels rather than by a computed
     * name — the serve cleaner and the sweep hold a key, never a box's name ({@link
     * KeyedBoxListing}, the bridge of task 2.1 of harden-verification-integrity; task 2.3 replaces
     * the key-scoped disposal with {@code KeptBox}). Containers go first, the task container before
     * its guard, then volumes, then networks, as in {@link #dispose(BoxName)}.
     */
    @Override
    public void dispose(String environmentKey) {
        KeyedBoxListing listing = new KeyedBoxListing(docker);
        List<String> containers = listed(listing, ObjectKind.CONTAINER, environmentKey);
        containers.stream()
                .filter(n -> n.startsWith(FactoryDockerLabels.CONTAINER_PREFIX))
                .forEach(n -> bestEffort(environmentKey, "remove container", DockerCommands.removeContainer(n)));
        containers.stream()
                .filter(n -> n.startsWith(FactoryDockerLabels.GUARD_PREFIX))
                .forEach(n -> bestEffort(environmentKey, "remove guard", DockerCommands.removeContainer(n)));
        listed(listing, ObjectKind.VOLUME, environmentKey)
                .forEach(n -> bestEffort(environmentKey, "remove volume", DockerCommands.removeVolume(n)));
        listed(listing, ObjectKind.NETWORK, environmentKey)
                .forEach(n -> bestEffort(environmentKey, "remove network", DockerCommands.removeNetwork(n)));
        disposed(environmentKey);
    }

    /** One listing of the bridge, best-effort: a failed one disposes nothing of that kind, with a trace. */
    private List<String> listed(KeyedBoxListing listing, ObjectKind kind, String environmentKey) {
        try {
            return listing.names(kind, environmentKey);
        } catch (RuntimeException e) {
            log.debug("best-effort dispose could not list the {} objects of environment {}", kind, environmentKey, e);
            return List.of();
        }
    }

    private static void disposed(String environmentKey) {
        // FR2 of harden-logging-observability: the disposal anchor, closing the lifecycle the
        // create/reattach anchors opened. Logged unconditionally after the steps because disposal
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
