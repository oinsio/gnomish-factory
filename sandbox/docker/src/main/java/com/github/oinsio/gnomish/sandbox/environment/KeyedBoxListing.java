package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import java.util.List;
import java.util.Optional;

/**
 * The bridge by which the paths that still reach an existing box by its task key find it now that
 * every name carries a suffix minted at creation (task 2.1 of harden-verification-integrity,
 * design D12): the reattach of {@code materialize}, the key-scoped keep ({@link
 * ContainerEnvironments#stopKeeping()}) and the key-scoped disposal ({@link
 * ContainerEnvironmentDisposal#dispose(String)}). Each lists the key's objects by the factory and
 * task labels every creation stamps, instead of computing a name. Task 2.3 replaces all three
 * with {@code KeptBox}, found by its stamp, and deletes this class.
 *
 * <p>Implements FR9 of harden-verification-integrity (the transition to it).
 */
@UntrustedParser
final class KeyedBoxListing {

    private final DockerCli docker;

    /**
     * @param docker the docker subprocess seam; never null
     */
    KeyedBoxListing(DockerCli docker) {
        this.docker = docker;
    }

    /**
     * A surviving task container of this key and role and its state line ({@link
     * DockerCommands#inspectContainerState}), the newest first when the runtime lists more than
     * one; empty when none is listed, or the listed one no longer answers the inspect.
     *
     * @throws DockerUnavailableException when the runtime is unreachable
     */
    Optional<Surviving> surviving(String taskKey, ObjectRole role) {
        String environmentKey = BoxName.environmentKey(taskKey, role);
        String prefix = FactoryDockerLabels.CONTAINER_PREFIX + environmentKey + "-";
        for (String listed : names(ObjectKind.CONTAINER, environmentKey)) {
            String suffix = listed.substring(Math.min(prefix.length(), listed.length()));
            if (listed.startsWith(prefix) && BoxName.SUFFIX.matcher(suffix).matches()) {
                BoxName name = new BoxName(taskKey, role, suffix);
                DockerResult state = docker.run(DockerCommands.inspectContainerState(listed));
                return state.ok() ? Optional.of(new Surviving(name, state)) : Optional.empty();
            }
        }
        return Optional.empty();
    }

    /**
     * A surviving box the reattach continues in.
     *
     * @param name the box's name, as its creation minted it
     * @param state the container's state line, which the reattach reads whether it runs
     */
    record Surviving(BoxName name, DockerResult state) {}

    /**
     * The names of the key's objects of {@code kind}, as the runtime lists them; empty when the
     * listing is refused.
     *
     * @throws DockerUnavailableException when the runtime is unreachable
     */
    List<String> names(ObjectKind kind, String environmentKey) {
        DockerResult listed = docker.run(DockerLifecycleCommands.listTaskObjects(kind, environmentKey));
        if (!listed.ok()) {
            return List.of();
        }
        // @UntrustedParser warrant (design D11): the listing becomes the names of objects the task
        //     label selected, each held to a factory prefix before any of them goes back to docker
        //     as an argument; none is shown to a reader.
        return listed.stdout()
                .forParsing()
                .lines()
                .map(String::strip)
                .filter(KeyedBoxListing::factoryNamed)
                .toList();
    }

    private static boolean factoryNamed(String name) {
        return name.startsWith(FactoryDockerLabels.CONTAINER_PREFIX)
                || name.startsWith(FactoryDockerLabels.GUARD_PREFIX)
                || name.startsWith(FactoryDockerLabels.VOLUME_PREFIX)
                || name.startsWith(FactoryDockerLabels.NETWORK_PREFIX);
    }
}
