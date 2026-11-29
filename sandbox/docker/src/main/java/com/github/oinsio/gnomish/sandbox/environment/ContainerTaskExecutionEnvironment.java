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
 * The container {@link TaskExecutionEnvironment} adapter (design D2, FR3): one internal-only
 * network, one working-copy volume, and one keep-alive container per box, all created through the
 * {@code docker} CLI as a subprocess (like git, never a socket library), each carrying the factory
 * labels and its stamp (FR11). {@code exec} runs inside the container against the volume working
 * copy; the file channel streams through {@code docker exec} ({@link ContainerFileChannel}); {@code
 * dispose} removes the box's objects as one idempotent, best-effort teardown. A box is only ever
 * created here, never entered again (design D12 of harden-verification-integrity), and its name is
 * in the process's {@link LiveBoxes} from before its creation until after its disposal (NFR-R3).
 *
 * <p>Git mechanics (design D3, FR3): {@code materialize} seeds the volume with a single-branch,
 * tagless clone of the task branch — the transfer owner's {@code SeedPath} value (design D6 of
 * own-git-transfer-argv) — from the factory's local clone, in a one-shot {@code run --rm} helper
 * that mounts the factory clone read-only, so no factory-clone path, remote address, or credential
 * ever exists inside the box. A runtime outage in {@code materialize} is the operator's precondition
 * and leaves as {@link ContainerRuntimeUnavailableException} (design D19 of add-sandbox-base-image);
 * every other operation's outage stays {@link DockerUnavailableException} (NFR-R1).
 *
 * <p>Implements FR3, FR4, FR10, FR11, NFR-R1, NFR-R2 of add-sandbox-core; FR6 of
 * add-parameter-count-gate; FR13 of tighten-spec-contract; FR14, NFR-R2 of add-sandbox-base-image;
 * FR1, NFR-S1, FR9, NFR-R3 of harden-verification-integrity.
 */
public final class ContainerTaskExecutionEnvironment implements TaskExecutionEnvironment {

    private static final Logger log = LoggerFactory.getLogger(ContainerTaskExecutionEnvironment.class);

    /** The working copy and every exec's directory; public for the harvest's fetch (FR5), never the port's (D1). */
    public static final String WORKING_COPY = "/gnomish/work";

    /** The scratch root: on the container layer, outside the volume, gone at dispose. */
    static final String SCRATCH = "/gnomish/scratch";

    /**
     * The sealed law directory (design D1 as amended of harden-verification-integrity): under the
     * root-owned {@code /}, so it cannot be renamed aside; written only by {@link ContainerSealedTree}.
     */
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

    /**
     * @param equipment the installation's box equipment: the docker seam, the container settings,
     *     the suffixes, the live set and the exec clock; never null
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
                equipment.imageContract());
        // FR3 of fix-docker-exec-env-argv: the one producer of this box's exec launches.
        this.launches = new ContainerExecLaunches(name, WORKING_COPY, allowlist.credentialNames());
    }

    /**
     * Creates the box under a name minted here, once (design D12 of harden-verification-integrity).
     * It only creates — nothing is inspected or listed first — so no existing box is entered again;
     * an existing box is reached only as a {@link KeptBox}. A creation that fails part-way releases
     * its name, leaving what it created to the sweep as a remnant (design D9).
     *
     * @throws ContainerRuntimeUnavailableException when the runtime is unreachable at any call of it
     */
    @Override
    public void materialize(String branch, @Nullable String commitPin) {
        String key = name.environmentKey();
        log.debug("container environment materializing on branch {} (pin {}) as key {}", branch, commitPin, key);
        BoxName minted = name.mint(equipment.suffixes());
        equipment.liveBoxes().reserveBox(minted);
        try {
            materializer.create(minted, branch, commitPin);
        } catch (DockerUnavailableException e) {
            equipment.liveBoxes().releaseBox(minted);
            throw new ContainerRuntimeUnavailableException(
                    "the container runtime is unreachable while materializing environment " + key + " ("
                            + e.getMessage() + ") — start Docker, or set DOCKER_HOST",
                    e);
        } catch (RuntimeException | Error e) {
            equipment.liveBoxes().releaseBox(minted);
            throw e;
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
        // Empty container base (D6, FR9): the composed names become value-less -e names on the argv.
        Map<String, String> env = allowlist.compose(List.of(), command.env());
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
        return channel().sealTree(LAW_DIR, tree);
    }

    @Override
    public void harvest() {
        String b = branch;
        if (b == null) {
            throw new IllegalStateException("environment not materialized: key " + name.environmentKey());
        }
        link.harvest(FactoryDockerLabels.containerName(name.name()), b);
    }

    @Override
    public void dispose() {
        channel = null;
        branch = null;
        // Best-effort and idempotent: the sweep removes what a failed dispose left, so the name leaves
        // the live set after the removal either way; an unnamed environment created nothing.
        name.named().ifPresent(created -> {
            new ContainerEnvironmentDisposal(docker).dispose(created);
            equipment.liveBoxes().releaseBox(created);
        });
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
