package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.app.port.git.GitSalvageFailedException;
import com.github.oinsio.gnomish.app.port.run.ContainerRuntimeUnavailableException;
import java.time.InstantSource;

/**
 * The creation of salvage helpers for one run (design D20 of harden-verification-integrity): each
 * under a name minted for its own creation, stamped by the run's ownership with the role {@link
 * ObjectRole#SALVAGE_HELPER} and the present tenure's instance and epoch, over the kept box's volume.
 *
 * <p>The helper's creation is one of the live set's named writers (design D18): its name enters the
 * process's {@link LiveBoxes} before the helper is created and leaves it after the helper is removed
 * ({@link SalvageHelper#dispose}), or at once when the creation did not go through (NFR-R3).
 *
 * <p>Implements FR9, NFR-R4 of harden-verification-integrity.
 */
final class SalvageHelpers {

    private final BoxEquipment equipment;
    private final RunOwnership ownership;
    private final BoxGitLink link;
    private final String branch;

    /**
     * @param equipment the installation's box equipment: the docker seam, the image and runtime, the
     *     suffixes and the exec clock; never null
     * @param ownership whose the helper is, asked for its stamp as it is created; never null
     * @param link the factory clone the salvage commit is harvested into; never null
     * @param branch the task branch every kept box of the run holds; never blank
     */
    SalvageHelpers(BoxEquipment equipment, RunOwnership ownership, BoxGitLink link, String branch) {
        this.equipment = equipment;
        this.ownership = ownership;
        this.link = link;
        this.branch = branch;
    }

    /**
     * Creates a salvage helper over {@code kept}'s volume.
     *
     * @return the helper, running; never null
     * @throws ContainerRuntimeUnavailableException when the runtime is unreachable: the operator's
     *     precondition, as at every box creation
     * @throws GitSalvageFailedException when the runtime refused the creation: the salvage could not
     *     run, so the resume stops with the kept box and its work untouched rather than continue
     *     past them — a round made on top would leave that work unsalvageable (a salvage commit on
     *     a superseded tip is a rewritten history the admission refuses)
     */
    SalvageHelper over(BoxName kept) {
        BoxName helper =
                new BoxName(kept.taskKey(), kept.role(), equipment.suffixes().next());
        BoxStamp stamp = ownership.stampFor(helper, ObjectRole.SALVAGE_HELPER);
        equipment.liveBoxes().reserveBox(helper);
        DockerResult created;
        try {
            created = equipment
                    .docker()
                    .run(SalvageHelperCommands.run(helper, kept, equipment.containerSettings(), stamp));
        } catch (DockerUnavailableException e) {
            equipment.liveBoxes().releaseBox(helper);
            throw new ContainerRuntimeUnavailableException(
                    "the container runtime is unreachable while creating a salvage helper for " + kept.environmentKey()
                            + " — start Docker, or set DOCKER_HOST",
                    e);
        } catch (RuntimeException e) {
            equipment.liveBoxes().releaseBox(helper);
            throw e;
        }
        SalvageHelper made =
                new SalvageHelper(equipment.docker(), helper, equipment.liveBoxes(), link, branch, clock());
        if (!created.ok()) {
            // A refused run may still have left a created container behind; its removal releases the name.
            made.dispose();
            throw new GitSalvageFailedException(
                    ownership.taskId(),
                    "salvage helper over the kept box " + FactoryDockerLabels.containerName(kept),
                    created.stderr());
        }
        return made;
    }

    private InstantSource clock() {
        return equipment.timing().equipment().clock();
    }
}
