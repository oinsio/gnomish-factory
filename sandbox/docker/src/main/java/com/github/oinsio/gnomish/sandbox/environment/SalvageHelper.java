package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.sandbox.CapabilityPassport;
import com.github.oinsio.gnomish.sandbox.ExecCommand;
import com.github.oinsio.gnomish.sandbox.ExecHandle;
import com.github.oinsio.gnomish.sandbox.LawDir;
import com.github.oinsio.gnomish.sandbox.SealedTree;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import com.github.oinsio.gnomish.subprocess.StdinSource;
import java.nio.charset.StandardCharsets;
import java.time.InstantSource;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A container created over a kept box's volume, in which the salvage of that box's interrupted
 * round runs (design D20 of harden-verification-integrity; ADR 0021, the salvage helper): the
 * sandbox image's clean layer, no network, the task user, and the old box's working copy at the
 * same path. Only two operations of the environment port are its: {@code exec}, which runs in the
 * helper and never in the old box, and {@code harvest}, the factory-side fetch of the salvage commit
 * from the helper ({@code ContainerHarvestFetch.url} names the helper's container). Every other
 * operation is refused: nothing is materialized, written, sealed or read through a helper.
 *
 * <p>Created only by {@link SalvageHelpers#over} and disposed by its creator, {@link KeptBox#salvage},
 * once the salvage returns or throws. It holds no process of the old box: the old container stays
 * as it was (stopped) until it is disposed.
 *
 * <p>Implements FR9, NFR-R4 of harden-verification-integrity.
 */
public final class SalvageHelper implements TaskExecutionEnvironment {

    private static final Logger log = LoggerFactory.getLogger(SalvageHelper.class);

    private final DockerCli docker;
    private final BoxName name;
    private final LiveBoxes live;
    private final String container;
    private final BoxGitLink link;
    private final String branch;
    private final InstantSource clock;

    /**
     * @param docker the docker client seam; never null
     * @param name the helper's name, minted at its creation and reserved in {@code live}; never null
     * @param live the process's live set, which the helper leaves after its removal; never null
     * @param link the factory clone the salvage commit is harvested into; never null
     * @param branch the task branch the helper's working copy holds; never blank
     * @param clock the source of an exec's start instant; never null
     */
    SalvageHelper(DockerCli docker, BoxName name, LiveBoxes live, BoxGitLink link, String branch, InstantSource clock) {
        this.docker = docker;
        this.name = name;
        this.live = live;
        this.container = FactoryDockerLabels.salvageHelperName(name);
        this.link = link;
        this.branch = branch;
        this.clock = clock;
    }

    /** The helper's container name: what an exec runs in and what the harvest fetches from. */
    String container() {
        return container;
    }

    @Override
    public void materialize(String branch, @Nullable String commitPin) {
        throw refused("materialize");
    }

    @Override
    public ExecHandle exec(ExecCommand command) {
        String input = command.stdin();
        StdinSource stdin = input == null ? StdinSource.NONE : StdinSource.of(input.getBytes(StandardCharsets.UTF_8));
        DockerExecLaunch launch = new DockerExecLaunch(
                SalvageHelperCommands.exec(container, stdin, command.command()), Map.of(), Set.of());
        return new HostExecHandle(docker.start(launch, command.stderr(), stdin), clock.instant());
    }

    @Override
    public void putFile(String path, byte[] content) {
        throw refused("putFile");
    }

    @Override
    public Optional<byte[]> readFile(String path, long sizeCap) {
        throw refused("readFile");
    }

    @Override
    public LawDir sealTree(SealedTree tree) {
        throw refused("sealTree");
    }

    @Override
    public void harvest() {
        link.harvest(container, branch);
    }

    /**
     * Removes the helper container (best-effort, idempotent); the kept box's volume stays. A removal
     * that fails leaves a helper the sweep disposes at once, as an unowned helper (design D14), with
     * a trace naming it here; either way the helper leaves the live set after it (NFR-R3).
     */
    @Override
    public void dispose() {
        try {
            remove();
        } finally {
            live.releaseBox(name);
        }
    }

    private void remove() {
        try {
            DockerResult removed = docker.run(SalvageHelperCommands.remove(container));
            if (!removed.ok()) {
                log.debug(
                        "salvage helper {} was not removed: {}",
                        container,
                        removed.stderr().forLog());
            }
        } catch (RuntimeException e) {
            log.debug("salvage helper {} was not removed", container, e);
        }
    }

    @Override
    public String scratchRoot() {
        throw refused("scratchRoot");
    }

    @Override
    public CapabilityPassport passport() {
        return CapabilityPassport.container();
    }

    private IllegalStateException refused(String operation) {
        return new IllegalStateException("a salvage helper only runs the salvage and serves its harvest; " + operation
                + " is refused (" + container + ")");
    }
}
