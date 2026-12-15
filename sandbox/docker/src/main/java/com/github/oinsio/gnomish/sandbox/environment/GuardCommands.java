package com.github.oinsio.gnomish.sandbox.environment;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure builders for the {@code docker} argument vectors of the egress guard
 * (design D4, FR7) — the guard's counterpart to {@link DockerCommands}, split
 * into its own file to honor the file-size invariant. Same discipline: every
 * method returns an immutable argv without the leading {@code docker} binary,
 * values are distinct list elements (never a shell string), and nothing here is
 * assembled from environment-originated content.
 *
 * <p>The guard's network alias and proxy port are not spelled here: they are the image contract's
 * ({@link ImageContract}), the values the sandbox base image bakes into its proxy configuration, so
 * every builder that needs them takes the contract as a parameter.
 *
 * <p>Implements FR7, FR8, NFR-O1 of add-sandbox-core; FR6 of add-sandbox-base-image; FR1 of
 * fix-egress-denial-channel.
 */
final class GuardCommands {

    /**
     * Where the guard container sees its factory-rendered config, mounted read-only. A path inside
     * the guard's own filesystem, shared with the addon script {@link EgressGuardConfig} renders —
     * not the guard's network alias, which is the image contract's.
     */
    static final String CONFIG_MOUNT = "/gnomish-guard";

    private GuardCommands() {}

    /**
     * {@code run -d} the guard: mitmdump in non-intercepting SNI/CONNECT mode
     * (the addon script forwards TLS unmodified — no interception, design D4),
     * factory-labelled, joined to the task's internal network, with the
     * factory-rendered config directory (addon script + allowlist) mounted
     * read-only. Config lives outside the box; the task container has no route
     * to the guard's filesystem (NFR-S2). {@code connection_strategy=lazy} keeps
     * the guard from dialing upstream before the addon's allowlist decision.
     *
     * <p>{@code flow_detail=0} and {@code termlog_verbosity=error} keep mitmdump quiet: the
     * daemon counts {@code --tail} over both streams of the guard's log, so a loud standard output
     * would evict the addon's records from the read's window even though only standard error is
     * parsed (design D2 of fix-egress-denial-channel, FR1).
     *
     * <p>The guard image's own declared volume paths — the default mitmproxy image
     * declares its confdir — are occupied by {@code overrides} after the read-only
     * config mount, so the guard leaves no anonymous volume behind (FR2, FR3 of
     * fix-image-declared-volumes). The CA the guard serves arrives through the config
     * mount, so an ephemeral confdir costs it nothing. The value is a required
     * parameter: a call site that skipped resolving it does not compile.
     *
     * <p>The guard answers on the contract's stable network alias — the container's own name is
     * per-task, but baked image configs need one address identical in every environment; aliases
     * are network-scoped, so concurrent tasks' guards never collide — and listens on the
     * contract's port (FR6 of add-sandbox-base-image).
     */
    static List<String> runGuard(
            BoxName name,
            String guardImage,
            String configDirHostPath,
            BoxStamp stamp,
            DeclaredVolumeOverrides overrides,
            ImageContract contract) {
        List<String> argv = new ArrayList<>(List.of("run", "-d", "--name", FactoryDockerLabels.guardName(name)));
        argv.addAll(FactoryDockerLabels.ownershipLabelArgs(stamp));
        argv.addAll(List.of(
                "--network",
                FactoryDockerLabels.networkName(name),
                "--network-alias",
                contract.guardAlias(),
                "-v",
                configDirHostPath + ":" + CONFIG_MOUNT + ":ro"));
        argv.addAll(overrides.argv());
        argv.addAll(List.of(
                guardImage,
                "mitmdump",
                "--mode",
                "regular",
                "--listen-port",
                Integer.toString(contract.guardPort()),
                "--set",
                "connection_strategy=lazy",
                "--set",
                "flow_detail=0",
                "--set",
                "termlog_verbosity=error",
                "-s",
                CONFIG_MOUNT + "/" + EgressGuardConfig.SCRIPT_FILE));
        return List.copyOf(argv);
    }

    /**
     * The proxy URL a box reaches the guard at: the contract's alias and port, the address the
     * sandbox base image bakes into its proxy configuration (FR6 of add-sandbox-base-image).
     */
    static String proxyUrl(ImageContract contract) {
        return "http://" + contract.guardAlias() + ":" + contract.guardPort();
    }

    /**
     * {@code network connect bridge} — the guard's second leg: the task network
     * is {@code --internal}, so the default bridge is the guard's (and therefore
     * the box's) only route out (design D4, FR7).
     */
    static List<String> connectBridge(BoxName name) {
        return List.of("network", "connect", "bridge", FactoryDockerLabels.guardName(name));
    }

    /**
     * {@code logs --tail} of the guard container, with neither {@code --timestamps} nor {@code
     * --since} — the one read of the guard's record stream, run by {@link GuardRecords} (design
     * D5, D13 of fix-egress-denial-channel): a record carries its own identity and the position is
     * the reader's last-read number per start, so no daemon timestamp is read or passed. The tail
     * bound stays the read's bound (NFR-C1).
     */
    static List<String> guardLogs(BoxName name, int tailLines) {
        return List.of("logs", "--tail", Integer.toString(tailLines), FactoryDockerLabels.guardName(name));
    }

    /** {@code inspect} the guard container's running state — the outage probe (NFR-R1). */
    static List<String> inspectGuardRunning(BoxName name) {
        return List.of("inspect", "-f", "{{.State.Running}}", FactoryDockerLabels.guardName(name));
    }

    /** {@code start} the stopped guard container — the cheap half of the guard restart (NFR-R1). */
    static List<String> startGuard(BoxName name) {
        return List.of("start", FactoryDockerLabels.guardName(name));
    }

    /** {@code rm -f} the guard container — teardown and the recreate half of the restart. */
    static List<String> removeGuard(BoxName name) {
        return List.of("rm", "-f", FactoryDockerLabels.guardName(name));
    }

    /**
     * {@code network inspect} the task network's {@code --internal} flag — the
     * self-check's isolation assertion input (FR8): a network created without
     * the flag is exactly the "silent protection degradation" class D5 names.
     */
    static List<String> inspectNetworkInternal(BoxName name) {
        return List.of("network", "inspect", "-f", "{{.Internal}}", FactoryDockerLabels.networkName(name));
    }

    /** {@code inspect} the task container's runtime in effect, compared against the configured one (FR8). */
    static List<String> inspectRuntime(BoxName name) {
        return List.of("inspect", "-f", "{{.HostConfig.Runtime}}", FactoryDockerLabels.containerName(name));
    }
}
