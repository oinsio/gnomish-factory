package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.subprocess.StdinSource;
import java.util.ArrayList;
import java.util.List;

/**
 * The {@code docker} argument vectors of a salvage helper (design D20 of
 * harden-verification-integrity): its creation over a kept box's volume and an exec in it. Same
 * contract as {@link DockerCommands}: every argv comes WITHOUT the leading {@code docker} binary,
 * and every value is a minted name, an operator setting or a factory constant, never text read from
 * a box.
 *
 * <p>Implements FR9, NFR-R4 of harden-verification-integrity.
 */
final class SalvageHelperCommands {

    /** The helper's idle command, the same keep-alive a box runs (see {@link DockerCommands}). */
    private static final List<String> KEEP_ALIVE = List.of("sleep", "2147483647");

    private SalvageHelperCommands() {}

    /**
     * {@code run -d --rm} the helper: the image's own task user (no {@code --user}), no network at
     * all, the configured runtime, an init to reap what its execs leave, and the kept box's volume at
     * the working copy's path as the working directory. {@code --rm} takes every anonymous volume an
     * image declaration made with the helper when it is removed.
     *
     * @param helper the name minted for this helper's creation; never null
     * @param kept the kept box whose volume the helper mounts; never null
     * @param settings the installation's image and runtime; never null
     * @param stamp the helper's stamp, role {@link ObjectRole#SALVAGE_HELPER}; never null
     */
    static List<String> run(BoxName helper, BoxName kept, TaskContainerSettings settings, BoxStamp stamp) {
        List<String> argv =
                new ArrayList<>(List.of("run", "-d", "--rm", "--name", FactoryDockerLabels.salvageHelperName(helper)));
        argv.addAll(FactoryDockerLabels.ownershipLabelArgs(stamp));
        argv.addAll(List.of(
                "--network",
                "none",
                "--runtime",
                settings.runtime(),
                "--init",
                "-v",
                FactoryDockerLabels.volumeName(kept) + ":" + ContainerTaskExecutionEnvironment.WORKING_COPY,
                "-w",
                ContainerTaskExecutionEnvironment.WORKING_COPY,
                settings.image()));
        argv.addAll(KEEP_ALIVE);
        return List.copyOf(argv);
    }

    /**
     * {@code exec} of {@code argv} in the helper, in the working copy, forwarding no variable: the
     * salvage runs git with hooks disabled at argv level and needs nothing from the factory's
     * environment. {@code -i} is added exactly when {@code stdin} carries input.
     */
    static List<String> exec(String container, StdinSource stdin, List<String> argv) {
        List<String> command = new ArrayList<>(List.of("exec", "-w", ContainerTaskExecutionEnvironment.WORKING_COPY));
        if (stdin != StdinSource.NONE) {
            command.add("-i");
        }
        command.add(container);
        command.addAll(argv);
        return List.copyOf(command);
    }

    /** {@code rm -f} the helper by name; with {@code --rm} at its creation, its anonymous volumes go too. */
    static List<String> remove(String container) {
        return DockerCommands.removeContainer(container);
    }
}
