package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.app.port.run.ContainerRuntimeUnavailableException;
import com.github.oinsio.gnomish.sandbox.CapabilityPassport;
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist;
import com.github.oinsio.gnomish.sandbox.ExecCommand;
import com.github.oinsio.gnomish.sandbox.ExecHandle;
import com.github.oinsio.gnomish.sandbox.LawDir;
import com.github.oinsio.gnomish.sandbox.SealedTree;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import com.github.oinsio.gnomish.subprocess.StdinSource;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The container {@link TaskExecutionEnvironment} adapter (design D2, FR3): one internal-only network,
 * one working-copy volume and one keep-alive container per box, created through the {@code docker}
 * CLI as a subprocess, each carrying the factory labels and its stamp (FR11). {@code exec} runs in the
 * container on the volume's working copy; the file channel streams through {@code docker exec}
 * ({@link ContainerFileChannel}); {@code dispose} is one idempotent, best-effort teardown. A box is
 * only created here, never entered again (D12 of harden-verification-integrity); each object carries
 * the epoch of its tenure (D15 as amended, ADR 0021 decision 7; NFR-R3). Once sealed, every child
 * gets {@link LawDir#VARIABLE} (D8 as amended).
 *
 * <p>Git mechanics (design D3, FR3): {@code materialize} seeds the volume with a single-branch,
 * tagless clone of the task branch — the transfer owner's {@code SeedPath} value (design D6 of
 * own-git-transfer-argv) — from the factory's local clone, in a one-shot {@code run --rm} helper
 * that mounts the factory clone read-only, so no factory-clone path, remote address, or credential
 * ever exists inside the box. A runtime outage in {@code materialize} leaves as {@link
 * ContainerRuntimeUnavailableException} (D19 of add-sandbox-base-image), any other as {@link
 * DockerUnavailableException} (NFR-R1).
 *
 * <p>Implements FR3, FR4, FR10, FR11, NFR-R1, NFR-R2 of add-sandbox-core; FR6 of add-parameter-count-gate;
 * FR13 of tighten-spec-contract; FR14, NFR-R2 of add-sandbox-base-image; FR1, NFR-S1, FR9, NFR-R3 of
 * harden-verification-integrity.
 */
public final class ContainerTaskExecutionEnvironment implements TaskExecutionEnvironment {

    private static final Logger log = LoggerFactory.getLogger(ContainerTaskExecutionEnvironment.class);

    /** The working copy and every exec's directory; public for the harvest's fetch (FR5), never the port's (D1). */
    public static final String WORKING_COPY = "/gnomish/work";
    /** The scratch root: on the container layer, outside the volume, gone at dispose. */
    static final String SCRATCH = "/gnomish/scratch";
    /** The sealed law directory (D1 as amended): under the root-owned {@code /}; written by {@link ContainerSealedTree}. */
    static final LawDir LAW_DIR = new LawDir("/gnomish-law");

    private final DockerCli docker;
    private final BoxNameCell name;
    private final BoxEquipment equipment;
    private final BoxGitLink link;
    private final ChildEnvAllowlist allowlist;
    private final ContainerMaterializer materializer;
    private final ContainerExecLaunches launches;
    private @Nullable ContainerFileChannel channel;
    private @Nullable String branch;
    private volatile @Nullable LawDir sealed; // handed to every child once sealed (D8 as amended)
    private volatile boolean stopped;

    /**
     * @param equipment the installation's box equipment (docker seam, container settings, suffixes,
     *     exec clock); never null
     * @param name the cell {@link #materialize} writes its box's minted name into, shared with the
     *     guard and the self-check built beside it (design D12 of harden-verification-integrity)
     * @param link the clone the working copy is seeded from (D3) and harvested into (FR5)
     * @param allowlist the layered child-environment allowlist (D6, FR9): only the composed names
     *     reach an exec child, each as a value-less {@code -e NAME} (FR3 of fix-docker-exec-env-argv)
     * @param ownership whose the run's objects are, asked for each object's stamp (design D14)
     */
    ContainerTaskExecutionEnvironment(
            BoxEquipment equipment,
            BoxNameCell name,
            BoxGitLink link,
            ChildEnvAllowlist allowlist,
            RunOwnership ownership) {
        this.docker = equipment.docker();
        this.name = name;
        this.equipment = equipment;
        this.link = link;
        this.allowlist = allowlist;
        this.materializer = new ContainerMaterializer(
                docker,
                name.environmentKey(),
                link.sourceClone(),
                equipment.containerSettings(),
                ownership,
                equipment.imageContract(),
                equipment.headroom());
        // FR3 of fix-docker-exec-env-argv: the one producer of this box's exec launches.
        this.launches = new ContainerExecLaunches(name, WORKING_COPY, allowlist.credentialNames());
    }

    /**
     * Creates the box under a name minted here, once (D12 of harden-verification-integrity), and
     * inspects or lists nothing first: an existing box is reached only as a {@link KeptBox}. A part-way
     * creation leaves what it created to the sweep as a remnant once the tenure ends (design D9).
     *
     * @throws ContainerRuntimeUnavailableException when the runtime is unreachable at any call of it
     * @throws com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskRefusedException too little free space (D17)
     */
    @Override
    public void materialize(String branch, @Nullable String commitPin) {
        String key = name.environmentKey();
        log.debug("container environment materializing on branch {} (pin {}) as key {}", branch, commitPin, key);
        BoxName minted = name.mint(equipment.suffixes());
        try {
            materializer.create(minted, branch, commitPin);
        } catch (DockerUnavailableException e) {
            throw new ContainerRuntimeUnavailableException(
                    "the container runtime is unreachable while materializing environment " + key + " ("
                            + e.getMessage() + ") — start Docker, or set DOCKER_HOST",
                    e);
        }
        channel = new ContainerFileChannel(docker, launches, WORKING_COPY, SCRATCH);
        this.branch = branch;
    }

    @Override
    public ExecHandle exec(ExecCommand command) {
        channel(); // refuses an environment not materialized
        // D20: the prompt becomes the source once, here; `-i` and the client's input file follow from it.
        String prompt = command.stdin();
        StdinSource stdin = prompt == null ? StdinSource.NONE : StdinSource.of(prompt.getBytes(StandardCharsets.UTF_8));
        // Empty container base (D6, FR9), then the sealed law directory: value-less -e names on the argv.
        Map<String, String> env = LawDir.carried(allowlist.compose(List.of(), command.env()), sealed);
        Process process = docker.start(launches.launch(env, stdin, command.command()), command.stderr(), stdin);
        Instant startedAt = equipment.timing().equipment().clock().instant();
        // FR1 of polish-sandbox-forensics: an exit 137 is annotated with the container's OOM state.
        return new OomAnnotatedExecHandle(
                new HostExecHandle(process, startedAt), docker, FactoryDockerLabels.containerName(name.name()));
    }

    @Override
    public void putFile(String path, byte[] content) {
        channel().putFile(path, content);
    }

    @Override
    public Optional<byte[]> readFile(String path, long sizeCap) {
        return channel().readFile(path, sizeCap);
    }

    @Override
    public LawDir sealTree(SealedTree tree) {
        LawDir dir = channel().sealTree(LAW_DIR, tree);
        sealed = dir;
        return dir;
    }

    @Override
    public void harvest() {
        String b = branch;
        if (b == null) {
            throw new IllegalStateException("environment not materialized: key " + name.environmentKey());
        }
        link.harvest(FactoryDockerLabels.containerName(name.name()), b);
    }

    /** Stops the container once, volume and network kept, as the keep stops one box (D13 as amended). */
    @Override
    public void stop() {
        if (!stopped) {
            stopped = true;
            name.named().ifPresent(created -> new ContainerEnvironmentKeeper(docker).stopKeeping(created));
        }
    }

    @Override
    public void dispose() {
        channel = null;
        branch = null;
        sealed = null;
        // Best-effort, idempotent: what a disposal left is named in one coded warning (D22 of
        // model-task-run-aggregate) and the sweep removes it later; unnamed, nothing exists.
        name.named().ifPresent(created -> new ContainerEnvironmentDisposal(docker).disposeReporting(created));
    }

    @Override
    public String scratchRoot() {
        return channel().scratch().toString();
    }

    @Override
    public CapabilityPassport passport() {
        return CapabilityPassport.container();
    }

    private ContainerFileChannel channel() {
        ContainerFileChannel c = channel;
        if (c == null) {
            throw new IllegalStateException("environment not materialized: key " + name.environmentKey());
        }
        return c;
    }
}
