package com.github.oinsio.gnomish.sandbox.environment;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keep semantics for an ended task's container environment (factory-serve delta, FR11): stops
 * the container but leaves the volume and network in place, so a later resume re-materializes
 * cheaply — the sole producer of the **kept environment** of `docs/glossary.md`.
 *
 * <p>Named for keeping, not for reaping: the aged-disposal duty this class once also carried
 * ({@code reapAged}) belongs entirely to {@link SandboxLifecycleSweep} (`sandbox-lifecycle`,
 * task 3.4 of add-serve-sandbox-lifecycle), which is the **environment reaper** the glossary
 * defines. Nothing here disposes of anything.
 *
 * <p>Implements FR11 of add-sandbox-core; FR2, NFR-O1, NFR-S1 of polish-sandbox-forensics; FR9 of
 * harden-verification-integrity.
 */
record ContainerEnvironmentKeeper(DockerCli docker) {

    private static final Logger log = LoggerFactory.getLogger(ContainerEnvironmentKeeper.class);

    /**
     * @param docker the docker subprocess seam; never null
     */
    ContainerEnvironmentKeeper {}

    /**
     * Stops the container of the box {@code name}, retaining its volume and network (keep
     * semantics). Best-effort: an already-stopped or already-gone container, or a runtime outage,
     * is a no-op, never an error.
     *
     * <p>A successful keep is announced at INFO naming the concrete container (FR2, UX1 of
     * polish-sandbox-forensics): this line, not the caller's, is where the operator reads what
     * survived a park, an abort or a rejected self-check, and it is a name that goes straight
     * into {@code docker logs} / {@code docker cp}. Only the object name reaches the line — no
     * environment value, no credential (NFR-S1).
     *
     * @param name the name of the box to keep, minted at its creation; never null
     * @return whether the runtime accepted the stop — {@code false} when the daemon refused it or
     *     was unreachable, so a caller for whom the kept box is evidence (the rejected-self-check
     *     path, FR3 of polish-sandbox-forensics) can say so at its own level. The caller that
     *     merely ends a run ignores it: keeping is best-effort there, as it always was.
     */
    boolean stopKeeping(BoxName name) {
        return stop(FactoryDockerLabels.containerName(name));
    }

    /**
     * Stops every task container of the round key {@code environmentKey}, found by its labels —
     * the key-scoped keep of a run's end, which holds no name ({@link KeyedBoxListing}, the bridge
     * of task 2.1 of harden-verification-integrity; task 2.3 replaces it with {@code KeptBox}).
     * Best-effort like {@link #stopKeeping(BoxName)}; a listing the runtime refuses keeps nothing.
     *
     * @param environmentKey the sanitized environment key of the ended task; never blank
     */
    void stopKeeping(String environmentKey) {
        List<String> names;
        try {
            names = new KeyedBoxListing(docker).names(ObjectKind.CONTAINER, environmentKey);
        } catch (RuntimeException e) {
            log.debug("best-effort keep of environment {} could not list its containers", environmentKey, e);
            return;
        }
        names.stream()
                .filter(n -> n.startsWith(FactoryDockerLabels.CONTAINER_PREFIX))
                .forEach(this::stop);
    }

    private boolean stop(String container) {
        try {
            DockerResult stopped = docker.run(DockerCommands.stop(container));
            if (!stopped.ok()) {
                // throwable-not-subject: docker answered with a status, not a thrown fault.
                log.debug(
                        "best-effort stop of {} was refused: {}",
                        container,
                        stopped.stderr().forLog());
                return false;
            }
            log.info("kept container {} stopped; its volume and network are retained for inspection", container);
            return true;
        } catch (RuntimeException e) {
            log.debug("best-effort stop of {} failed", container, e);
            return false;
        }
    }
}
