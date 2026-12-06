package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.subprocess.StdinSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The one producer of {@link DockerExecLaunch} values for one container environment (design D2
 * of fix-docker-exec-env-argv): it holds the box's name cell, the in-box working directory and the
 * withheld credential names — fixed when the environment is built — and builds each exec's argv
 * from the keys of the very map it pairs the argv with, so "flag names == delivered keys" holds by
 * construction. No caller beside it reaches {@link DockerCommands#exec} for a streaming exec (the
 * one exemption is the materializer's scratch {@code mkdir}, a management command, D4).
 *
 * <p>Pure: no live box, no network, no I/O.
 *
 * <p>Implements FR3, NFR-S4 of fix-docker-exec-env-argv; FR1 of harden-verification-integrity.
 */
final class ContainerExecLaunches {

    private static final List<String> ROOT = List.of("--user", "0");

    private final BoxNameCell name;
    private final String workdir;
    private final Set<String> withheld;

    /**
     * The producer for one container.
     *
     * @param name the cell naming the box, minted by its materialize before any exec (design D12
     *     of harden-verification-integrity); never null
     * @param workdir the in-box working directory each exec runs in; never null
     * @param withheld the allowlist's declared credential names, withheld from the docker client's
     *     environment; never null
     */
    ContainerExecLaunches(BoxNameCell name, String workdir, Set<String> withheld) {
        this.name = name;
        this.workdir = workdir;
        this.withheld = Set.copyOf(withheld);
    }

    /**
     * The box's environment key, for a diagnostic that names the box an exec ran in (the file
     * channel's truncation warning); never an input to an argv.
     *
     * @return the environment key; never null
     */
    String key() {
        return name.environmentKey();
    }

    /**
     * One exec's launch: the argv names exactly {@code env}'s keys, in its iteration order, and the
     * launch carries {@code env} itself as the client environment's values.
     *
     * @param env the composed variables to forward into the box; never null, may be empty
     * @param stdin the child's input; {@code -i} is added exactly when it carries input
     * @param argv the in-box command; never null
     * @return the launch; never null
     */
    DockerExecLaunch launch(Map<String, String> env, StdinSource stdin, List<String> argv) {
        return new DockerExecLaunch(
                DockerCommands.exec(name.name(), workdir, env.keySet(), stdin, argv), env, withheld);
    }

    /**
     * The one exec of this box that runs as root, the seal of the law tree (design D1 of
     * harden-verification-integrity): {@link #launch}'s argv with no variable forwarded and {@code
     * --user 0} right after the {@code exec} subcommand, where {@code docker} takes it. Every other
     * launch names no user, so it runs as the image's task user.
     *
     * <p>Implements FR1, NFR-S1 of harden-verification-integrity.
     *
     * @param stdin the child's input; {@code -i} is added exactly when it carries input
     * @param argv the in-box command; never null
     * @return the launch; never null
     */
    DockerExecLaunch asRoot(StdinSource stdin, List<String> argv) {
        List<String> command = new ArrayList<>(DockerCommands.exec(name.name(), workdir, Set.of(), stdin, argv));
        command.addAll(1, ROOT);
        return new DockerExecLaunch(command, Map.of(), withheld);
    }
}
