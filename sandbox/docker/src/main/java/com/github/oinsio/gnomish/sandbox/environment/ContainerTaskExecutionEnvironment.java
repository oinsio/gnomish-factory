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
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The container {@link TaskExecutionEnvironment} adapter (design D2, FR3): one internal-only
 * network, one working-copy volume, and one keep-alive container per task, all created through the
 * {@code docker} CLI as a subprocess (like git, never a socket library). {@code exec} runs inside the
 * container against the volume working copy; the factory↔environment file channel streams through
 * {@code docker exec} ({@link ContainerFileChannel}); {@code dispose} removes all three objects as
 * one idempotent, best-effort teardown. Every created object carries factory labels so the startup
 * orphan sweep can find it (FR11).
 *
 * <p>Git mechanics (design D3, FR3): {@code materialize} seeds the volume with a single-branch,
 * tagless clone of the task branch — the transfer owner's {@code SeedPath} value, rendered into the
 * helper's script (design D6 of own-git-transfer-argv) — from the factory's local clone, executed by
 * a one-shot {@code run --rm} helper that mounts the factory clone read-only — the task container
 * itself mounts only the volume, so no factory-clone path, remote address, or credential ever exists
 * inside the box. The fast-forward-only fetch behind {@code harvest} arrives with the harvest task
 * (FR5). A runtime outage in {@code materialize} is the operator's precondition and leaves as
 * {@link ContainerRuntimeUnavailableException} (design D19 of add-sandbox-base-image); every other
 * operation's outage stays {@link DockerUnavailableException}, an infrastructure failure (NFR-R1).
 *
 * <p>Implements FR3, FR4, FR10, FR11, NFR-R1, NFR-R2 of add-sandbox-core; FR6 of
 * add-parameter-count-gate (the materialize half is an instance held here); FR13 of
 * tighten-spec-contract (the installation's equipment arrives as one {@link BoxEquipment}, the
 * task's inputs beside it); FR14, NFR-R2 of add-sandbox-base-image (the runtime at materialize);
 * FR1, NFR-S1 of harden-verification-integrity ({@link #sealTree}, the one root exec); FR9 of
 * harden-verification-integrity (the box's name minted at its creation).
 */
public final class ContainerTaskExecutionEnvironment implements TaskExecutionEnvironment {

    private static final Logger log = LoggerFactory.getLogger(ContainerTaskExecutionEnvironment.class);

    /**
     * The volume mount point and working directory of every {@code exec} — the git clone's root.
     * Public because {@link ContainerHarvest} addresses the in-box repository by this fixed path in
     * its fetch transport (FR5); a container-adapter convention, never part of the port (D1).
     */
    public static final String WORKING_COPY = "/gnomish/work";

    /** The per-environment scratch root: on the container layer, outside the volume, gone at dispose. */
    static final String SCRATCH = "/gnomish/scratch";

    /**
     * The sealed law directory (design D1 of harden-verification-integrity, as amended 2026-11-29):
     * outside {@code /gnomish}, which the task user owns, directly under the root-owned {@code /}, so
     * no directory on its path is writable by the task user and the sealed tree cannot be renamed
     * aside or replaced. Created and written only by the one root exec of {@link ContainerSealedTree}.
     */
    static final LawDir LAW_DIR = new LawDir("/gnomish-law");

    private final DockerCli docker;
    private final BoxNameCell name;
    private final BoxSuffixes suffixes;
    private final BoxGitLink link;
    private final InstantSource clock;
    private final ChildEnvAllowlist allowlist;
    private final ContainerMaterializer materializer;
    private final ContainerExecLaunches launches;

    private @Nullable ContainerFileChannel channel;
    private @Nullable String branch;

    /**
     * Takes the installation's {@link BoxEquipment} whole beside the task's own inputs (design D12
     * of tighten-spec-contract): the members it uses — docker seam, container settings, clock — are
     * the installation half, and declaring them loose beside the link and the allowlist is the mixed
     * parameter list the {@code sandbox/execution-environment} capability rules out.
     *
     * @param equipment the installation's box equipment: the docker seam, the operator-configured
     *     image (required, validated as the settings are built), runtime, limits, disk-quota opt-in
     *     and the exec clock; never null
     * @param name the cell this environment's {@link #materialize} writes the name of its box into,
     *     shared with the guard and the self-check built beside it (design D12 of
     *     harden-verification-integrity); never null
     * @param link the clone the working copy is seeded from (D3) and harvested into (FR5)
     * @param allowlist the layered child-environment allowlist (D6, FR9); the container base is
     *     empty — only the composed names reach an exec child, each as a value-less {@code -e NAME},
     *     its declared credential names withheld from the docker client (FR3 of
     *     fix-docker-exec-env-argv); the image's own {@code ENV} supplies the rest; never null
     * @param projectId the project identity stamped, with the ownership mode, on every object created
     */
    ContainerTaskExecutionEnvironment(
            BoxEquipment equipment, BoxNameCell name, BoxGitLink link, ChildEnvAllowlist allowlist, String projectId) {
        this.docker = equipment.docker();
        this.name = name;
        this.suffixes = equipment.suffixes();
        this.link = link;
        this.clock = equipment.timing().equipment().clock();
        this.allowlist = allowlist;
        this.materializer = new ContainerMaterializer(
                docker,
                name.environmentKey(),
                link.sourceClone(),
                equipment.containerSettings(),
                equipment.ownership(projectId),
                equipment.imageContract());
        // FR3 of fix-docker-exec-env-argv: the one producer of this box's exec launches (the agent's
        // exec, the file channel's execs); the docker client withholds the declared credential names.
        this.launches = new ContainerExecLaunches(name, WORKING_COPY, allowlist.credentialNames());
    }

    /**
     * Creates the box under a name minted here, once (design D12 of harden-verification-integrity),
     * or reattaches to a surviving box of this task key and role, adopting its name (the bridge
     * of {@link KeyedBoxListing}, which task 2.3 removes with the reattach).
     *
     * @throws ContainerRuntimeUnavailableException when the runtime is unreachable at any docker call
     *     of the materialize, the first being the listing both create and reattach start from
     */
    @Override
    public void materialize(String branch, @Nullable String commitPin) {
        String key = name.environmentKey();
        log.debug("container environment materializing on branch {} (pin {}) as key {}", branch, commitPin, key);
        try {
            var surviving = new KeyedBoxListing(docker).surviving(name.taskKey(), name.role());
            if (surviving.isPresent()) {
                name.adopt(surviving.get().name());
                materializer.reattach(surviving.get().name(), surviving.get().state(), branch, commitPin);
            } else {
                materializer.create(name.mint(suffixes), branch, commitPin);
            }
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
        // Empty container base (D6, FR9): passthrough plus the factory-set fragment become the
        // launch's value-less -e names (FR3 of fix-docker-exec-env-argv), never a value on the argv.
        Map<String, String> env = allowlist.compose(List.of(), command.env());
        Process process = docker.start(launches.launch(env, stdin, command.command()), command.stderr(), stdin);
        Instant startedAt = clock.instant();
        // FR1 of polish-sandbox-forensics: an exit 137 is annotated with the container's own OOM
        // state — advisory only, at this one seam every in-box process passes through.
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
        // Best-effort and idempotent, shared with the serve cleaner: a gone object or a down runtime
        // must not make teardown throw — the orphan sweep removes whatever a failed dispose left. An
        // environment whose materialize never named a box created nothing to remove.
        name.named().ifPresent(created -> new ContainerEnvironmentDisposal(docker).dispose(created));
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
