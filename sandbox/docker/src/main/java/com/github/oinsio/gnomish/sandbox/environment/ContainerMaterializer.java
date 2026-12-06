package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.subprocess.StdinSource;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@code materialize} half of {@link ContainerTaskExecutionEnvironment} (design D3, FR3 of
 * add-sandbox-core): creating a box — network, volume, seed clone, task container, scratch — and
 * nothing else; an existing box is never entered again (design D12 of
 * harden-verification-integrity). An instance the environment constructs once with the key, the
 * seed source, the container settings and the run's ownership (design D11 of
 * add-parameter-count-gate); {@link #create} takes only the per-call values, the box's name among
 * them. Every object it creates takes its stamp from {@link
 * RunOwnership#stampFor} as it is created — the two probes, the network, the volume, the seed helper
 * and the container — so a {@code tracked} box whose task holds no claim epoch is refused at the
 * first probe, before any object exists (design D14 as amended of harden-verification-integrity).
 *
 * <p>The creation ends at an INFO anchor naming the environment key, the branch and the image (FR2
 * of harden-logging-observability) — the remote end of the lifecycle a {@code taskId} grep
 * otherwise loses sight of, logged here at its own choke point rather than pulled through the
 * application's anchor vocabulary, which this module cannot see (design D2).
 *
 * <p>Every failure thrown from here names the task container concretely ({@code
 * gnomish-box-<key>-<suffix>}) beside the environment key, so an operator pastes it into {@code docker
 * logs} / {@code docker cp} without deriving it by hand (FR2, UX1 of polish-sandbox-forensics).
 *
 * <p>Implements FR6 of add-parameter-count-gate; FR5 of add-sandbox-base-image; FR9, FR11 of
 * harden-verification-integrity.
 */
final class ContainerMaterializer {

    private static final Logger log = LoggerFactory.getLogger(ContainerMaterializer.class);

    private final DockerCli docker;
    private final String key;
    private final Path sourceClone;
    private final TaskContainerSettings settings;
    private final RunOwnership ownership;
    private final BoxGitFloor boxGit;
    private final ImageContractCheck imageContract;
    private final BoxHeadroom headroom;

    /**
     * @param docker the docker subprocess seam; never null
     * @param key the environment key of the box, for its log lines and messages; never blank
     * @param sourceClone the factory clone the volume is seeded from, mounted read-only into the
     *     one-shot seed helper only; never null
     * @param settings the image, runtime, limits and quota flag the task container runs with
     * @param ownership the run's ownership, asked for the stamp of every object created here
     * @param imageContract the check the sandbox image's contract label must pass (FR5)
     * @param headroom the free-space ask before the box's first object (design D17)
     */
    ContainerMaterializer(
            DockerCli docker,
            String key,
            Path sourceClone,
            TaskContainerSettings settings,
            RunOwnership ownership,
            ImageContractCheck imageContract,
            BoxHeadroom headroom) {
        this.docker = docker;
        this.key = key;
        this.sourceClone = sourceClone;
        this.settings = settings;
        this.ownership = ownership;
        this.boxGit = new BoxGitFloor(docker);
        this.imageContract = imageContract;
        this.headroom = headroom;
    }

    /** The fresh-materialize path (FR3): network, volume, seed clone, container, scratch, named from {@code name}. */
    void create(BoxName name, String branch, @Nullable String commitPin) {
        String image = settings.image();
        // The image's one inspection (design D3 of add-sandbox-base-image) comes first, before any
        // object exists: what it says decides the box's declared-volume overrides below, and an
        // image the runtime cannot answer for is refused with nothing left behind.
        ImageFacts facts = imageFacts(image, name);
        // FR5, NFR-R1 of add-sandbox-base-image: the contract label is judged from the same facts,
        // before the git probe's helper container — no second inspection, no container start.
        imageContract.require(facts);
        // FR14, design D17 of harden-verification-integrity: the runtime's free space is asked before
        // any object of the box exists — under the thresholds the run's own unowned leftovers are
        // disposed and it is read again, still under it is the run's typed refusal.
        headroom.require(docker, image, ownership.stampFor(name, ObjectRole.PROBE));
        // The seed clone runs with the image's own git and reads the reftable factory clone: an
        // image below the floor is refused before any object exists (design D13 as amended). Like the
        // free-space probe before it, it is stamped where a tracked creation with no claim epoch is
        // refused (design D14 as amended of harden-verification-integrity).
        boxGit.require(image, ownership.stampFor(name, ObjectRole.PROBE));
        // The names are minted for this creation, so no earlier object can hold them: a network
        // answering "already exists" is this creation's own (a retried create), and any other
        // network-create failure is real. Volume create is idempotent by docker itself.
        DockerResult network = docker.run(DockerCommands.createNetwork(name, ownership.stampFor(name, name.role())));
        if (!network.ok() && !network.stderr().contains("already exists")) {
            throw new DockerCommandFailedException(
                    "create network", key, FactoryDockerLabels.containerName(name), network.stderr());
        }
        management(DockerCommands.createVolume(name, ownership.stampFor(name, name.role())), "create volume", name);
        // Seed the volume before the task container exists: the clone runs in a one-shot helper
        // that mounts the factory clone read-only, so the task container never sees it (D3, FR3).
        management(seedClone(name, image, branch, commitPin), "seed clone", name);
        // The image's declared volume paths come from the facts read above, at the call site that
        // owns the runtime-outage policy, and never inside the pure argv builder (design D3 of
        // fix-image-declared-volumes): a declared path with no explicit mount would otherwise get an
        // anonymous, unlabelled volume the lifecycle model cannot see. The working copy is the one
        // destination this container mounts itself, so an image declaring it keeps the factory's
        // volume.
        DeclaredVolumeOverrides overrides =
                DeclaredVolumeOverrides.resolve(facts, Set.of(ContainerTaskExecutionEnvironment.WORKING_COPY));
        management(
                DockerCommands.runContainer(new ContainerRunSpec(
                        name,
                        image,
                        settings.runtime(),
                        settings.limits(),
                        settings.enforceDiskQuota(),
                        ContainerTaskExecutionEnvironment.WORKING_COPY,
                        ownership.stampFor(name, name.role()),
                        overrides)),
                "run container",
                name);
        // The scratch mkdir is a management command, bounded through `docker.run`, not a streaming
        // exec, so it takes its argv from the builder directly with no name to forward — the one
        // exemption from `ContainerExecLaunches` (design D4 of fix-docker-exec-env-argv).
        management(
                DockerCommands.exec(
                        name,
                        ContainerTaskExecutionEnvironment.WORKING_COPY,
                        Set.of(),
                        StdinSource.NONE,
                        List.of("mkdir", "-p", ContainerTaskExecutionEnvironment.SCRATCH)),
                "create scratch",
                name);
        // FR2: the creation anchor, logged after the last step — a materialize that threw part-way
        // created nothing, and its throw reports it. The override set rides this anchor (design D7):
        // one lifecycle event, one anchor; what the declared paths became is part of "created".
        log.info(
                "container environment {} created for branch {} (image {}); declared volumes made ephemeral: {}",
                key,
                branch,
                image,
                overrides.describe());
    }

    /** The one-shot seed helper's argv, stamped as the box's seed helper as it is created. */
    private List<String> seedClone(BoxName name, String image, String branch, @Nullable String pin) {
        return DockerCommands.seedClone(
                name,
                image,
                sourceClone.toAbsolutePath().toString(),
                branch,
                pin,
                ownership.stampFor(name, ObjectRole.SEED_HELPER));
    }

    /**
     * The sandbox image's facts, read once for this box (design D3 of add-sandbox-base-image), with
     * the owner's refusal re-thrown under this class's own naming convention: an image whose
     * configuration cannot be read fails the materialize as an infrastructure failure (NFR-R1,
     * design D4 of fix-image-declared-volumes) rather than proceeding with an empty override set,
     * which would silently recreate the anonymous-volume leak. The message names the task
     * container an operator would reach for, exactly as {@link #management} does.
     */
    private ImageFacts imageFacts(String image, BoxName name) {
        try {
            return ImageFacts.read(docker, image);
        } catch (DockerCommandFailedException e) {
            // The lower message is already inert — it was composed from the carrier docker wrote
            // (design D5) — so it is folded as text and the original stays attached as the cause.
            throw new DockerCommandFailedException(
                    "inspect image",
                    key,
                    FactoryDockerLabels.containerName(name),
                    UntrustedText.subprocess(String.valueOf(e.getMessage())),
                    e);
        }
    }

    /**
     * Runs one management command and fails loudly on a non-zero answer, naming the task
     * container the operator would pass to {@code docker logs} / {@code docker cp} — not only
     * the environment key it is derivable from (FR2, UX1 of polish-sandbox-forensics). Only the
     * derived object name and the runtime's own answer reach the message; no environment value
     * or credential does (NFR-S1).
     */
    private void management(List<String> argv, String what, BoxName name) {
        DockerResult result = docker.run(argv);
        if (!result.ok()) {
            throw new DockerCommandFailedException(what, key, FactoryDockerLabels.containerName(name), result.stderr());
        }
    }
}
