package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.subprocess.StdinSource;
import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@code materialize} half of {@link ContainerTaskExecutionEnvironment} (design D3, FR3 of
 * add-sandbox-core): reattaching to a kept container or creating a fresh one — network, volume,
 * seed clone, task container, scratch. An instance the environment constructs once with the key,
 * the seed source, the container settings and the ownership it materializes under (design D11 of
 * add-parameter-count-gate); {@link #reattach} and {@link #create} take only the per-call values,
 * the box's name among them.
 *
 * <p>Both halves end at an INFO anchor naming the environment key, the branch and the image (FR2
 * of harden-logging-observability) — the remote end of the lifecycle a {@code taskId} grep
 * otherwise loses sight of, logged here at its own choke point rather than pulled through the
 * application's anchor vocabulary, which this module cannot see (design D2).
 *
 * <p>Every failure thrown from here names the task container concretely ({@code
 * gnomish-box-<key>-<suffix>}) beside the environment key, so an operator pastes it into {@code docker
 * logs} / {@code docker cp} without deriving it by hand (FR2, UX1 of polish-sandbox-forensics).
 *
 * <p>A reattach creates no box, so it reads no image facts and checks no image contract (FR5 of
 * add-sandbox-base-image). Implements FR6 of add-parameter-count-gate; FR5 of add-sandbox-base-image.
 */
@UntrustedParser
final class ContainerMaterializer {

    private static final Logger log = LoggerFactory.getLogger(ContainerMaterializer.class);

    private final DockerCli docker;
    private final String key;
    private final Path sourceClone;
    private final TaskContainerSettings settings;
    private final ObjectOwnership ownership;
    private final BoxGitFloor boxGit;
    private final ImageContractCheck imageContract;

    /**
     * @param docker the docker subprocess seam; never null
     * @param key the environment key of the box, for its log lines and messages and the labels of
     *     the git probe; never blank
     * @param sourceClone the factory clone the volume is seeded from, mounted read-only into the
     *     one-shot seed helper only; never null
     * @param settings the image, runtime, limits and quota flag the task container runs with
     * @param ownership the mode and project identity stamped on every object created here
     * @param imageContract the check the sandbox image's contract label must pass (FR5)
     */
    ContainerMaterializer(
            DockerCli docker,
            String key,
            Path sourceClone,
            TaskContainerSettings settings,
            ObjectOwnership ownership,
            ImageContractCheck imageContract) {
        this.docker = docker;
        this.key = key;
        this.sourceClone = sourceClone;
        this.settings = settings;
        this.ownership = ownership;
        this.boxGit = new BoxGitFloor(docker, key, ownership);
        this.imageContract = imageContract;
    }

    /**
     * The keep/resume half of FR6: the task container survived (kept after a park, or an
     * interrupted run) — start it if stopped and reuse its volume as-is; a commit pin is still
     * applied through the idempotent seed helper. Nothing is re-cloned: the surviving volume may
     * hold the only copy of unrecorded work.
     */
    void reattach(BoxName name, DockerResult inspect, String branch, @Nullable String commitPin) {
        String image = settings.image();
        // FR2 of harden-logging-observability: a container environment's lifecycle is anchored at
        // INFO at its own choke point. Reattaching is the transition an operator most needs to see
        // named — the surviving volume may hold the only copy of unrecorded work, so "reattached"
        // and "created" mean very different things about what the run started from.
        log.info("container environment {} reattached for branch {} (image {})", key, branch, image);
        // @UntrustedParser warrant (design D11): the inspect answer becomes one boolean — is the
        //     surviving container already running — and no text leaves the carrier.
        boolean running = inspect.stdout().forParsing().strip().startsWith("true");
        if (!running) {
            management(DockerCommands.startContainer(FactoryDockerLabels.containerName(name)), "start container", name);
        }
        if (commitPin != null) {
            boxGit.require(image);
            management(
                    DockerCommands.seedClone(
                            name, image, sourceClone.toAbsolutePath().toString(), branch, commitPin, ownership),
                    "pin working copy",
                    name);
        }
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
        // The seed clone runs with the image's own git and reads the reftable factory clone: an
        // image below the floor is refused before any object exists (design D13 as amended).
        boxGit.require(image);
        // A surviving network (e.g. a container removed by hand, network left behind) is reused;
        // any other network-create failure is real. Volume create is idempotent by docker itself.
        DockerResult network = docker.run(DockerCommands.createNetwork(name, ownership));
        if (!network.ok() && !network.stderr().contains("already exists")) {
            throw new DockerCommandFailedException(
                    "create network", key, FactoryDockerLabels.containerName(name), network.stderr());
        }
        management(DockerCommands.createVolume(name, ownership), "create volume", name);
        // Seed the volume before the task container exists: the clone runs in a one-shot helper
        // that mounts the factory clone read-only, so the task container never sees it (D3, FR3).
        management(
                DockerCommands.seedClone(
                        name, image, sourceClone.toAbsolutePath().toString(), branch, commitPin, ownership),
                "seed clone",
                name);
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
                        ownership,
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
