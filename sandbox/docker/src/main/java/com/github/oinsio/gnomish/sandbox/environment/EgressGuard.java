package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import com.github.oinsio.gnomish.sandbox.DenialCursor;
import com.github.oinsio.gnomish.sandbox.DenialRead;
import com.github.oinsio.gnomish.sandbox.DenialRestoration;
import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The factory-managed egress guard of one task environment (design D4, FR7):
 * a mitmdump container in non-intercepting SNI/CONNECT mode, joined to the
 * task's internal network and to the default bridge — the box's single route
 * out. The allowlist is rendered from operator config into a factory-private
 * directory the guard mounts read-only ({@link EgressGuardConfig}); DNS is
 * resolved by the guard (the box hands it CONNECT host names and has no port-53
 * route of its own on the internal network).
 *
 * <p>Lifecycle: {@link #ensureRunning()} converges the guard to a running state
 * — create it when missing, start it when stopped, recreate it once when
 * anything else is wrong — and throws {@link GuardUnavailableException} when it
 * cannot (an infrastructure failure, NFR-R1: in-flight checks classify as
 * cannot-verify, no attempt burned). The guard container carries the factory
 * and task labels, so disposal ({@code ContainerEnvironmentDisposal}) and the
 * startup orphan sweep reclaim it exactly like the box, volume, and network
 * (NFR-R2). Denials are read back as structured findings via {@link
 * #readDenials()} (NFR-O1). {@link #probeRunning()} is the same liveness check without the
 * repair, for the round boundaries where a dead guard must surface rather than be healed (design
 * D14 of tighten-spec-contract).
 *
 * <p>Every {@link GuardUnavailableException} names the guard container concretely ({@code
 * gnomish-guard-<key>-<suffix>}), so an operator starts {@code docker logs} from the message alone
 * rather than deriving the name from the environment key (FR2, UX1 of
 * polish-sandbox-forensics). Only object names and the runtime's own answer reach the message —
 * never an environment value or a credential (NFR-S1).
 *
 * <p>Implements FR7, NFR-O1, NFR-R1 of add-sandbox-core; FR2, NFR-S1 of
 * polish-sandbox-forensics; NFR-R1 of add-sandbox-core as probed per round by D14 of
 * tighten-spec-contract.
 */
@UntrustedParser
public final class EgressGuard {

    private static final Logger log = LoggerFactory.getLogger(EgressGuard.class);

    private final DockerCli docker;
    private final BoxNameCell name;
    private final String guardImage;
    private final List<String> allowlist;
    private final Path configDir;
    private final GuardDenialReads reads;
    private final RunOwnership ownership;

    /**
     * @param docker the docker subprocess seam; never null
     * @param name the cell naming the guarded box, minted by its materialize before the guard is
     *     brought up (design D12 of harden-verification-integrity); never null
     * @param guardImage the operator-configured {@code factory.sandbox.guard-image}; never blank
     * @param allowlist the box's admitted names — the operator's {@code factory.egress.sandbox} and
     *     the law's executor egress; never null, may be empty (default-deny with nothing allowed)
     * @param configDir the factory-private directory the guard config renders into and the guard
     *     container mounts read-only; never inside a working copy or scratch area
     * @param ownership the run's ownership, asked for the guard container's stamp as it is created
     *     (FR2 of add-serve-sandbox-lifecycle; design D14 of harden-verification-integrity); never
     *     null
     */
    EgressGuard(
            DockerCli docker,
            BoxNameCell name,
            String guardImage,
            List<String> allowlist,
            Path configDir,
            RunOwnership ownership) {
        this.docker = docker;
        this.name = name;
        this.guardImage = guardImage;
        this.allowlist = List.copyOf(allowlist);
        this.configDir = configDir;
        this.reads = new GuardDenialReads(docker, name);
        this.ownership = ownership;
    }

    /**
     * Converges the guard to a running container: renders the config
     * (idempotent), then creates a missing guard, starts a stopped one, and
     * recreates on anything else — one repair pass, then verification.
     *
     * @throws GuardUnavailableException if the guard is still not running after the repair pass
     * @throws DockerUnavailableException if the runtime itself is unreachable
     */
    public void ensureRunning() {
        EgressGuardConfig.render(configDir, allowlist);
        DockerResult state = inspect();
        if (live(state)) {
            return;
        }
        // The guard image is inspected at most once per pass (design D3 of add-sandbox-base-image):
        // the facts a first creation read are handed to the recreation rather than asked again.
        DeclaredVolumeOverrides overrides = null;
        if (state.ok()) {
            log.info("egress guard for {} is stopped; restarting it (NFR-R1)", name.environmentKey());
            repairStep("start", docker.run(GuardCommands.startGuard(name.name())));
        } else {
            log.info("egress guard for {} is missing; creating it", name.environmentKey());
            overrides = guardOverrides();
            create(overrides);
        }
        DockerResult repaired = inspect();
        if (live(repaired)) {
            return;
        }
        log.warn(
                OperatorEvent.EGRESS_GUARD_RECREATED.head() + "egress guard for {} did not come up; recreating it once",
                name.environmentKey());
        repairStep("remove", docker.run(GuardCommands.removeGuard(name.name())));
        create(overrides != null ? overrides : guardOverrides());
        DockerResult recreated = inspect();
        if (!live(recreated)) {
            throw new GuardUnavailableException(
                    "egress guard for " + name.environmentKey() + " (container "
                            + FactoryDockerLabels.guardName(name.name()) + ") could not be started",
                    recreated.stderr());
        }
    }

    /**
     * The guard's liveness probe without the restart (design D14 of tighten-spec-contract): the
     * same check {@link #ensureRunning()} opens with — one inspect, read by the same predicate —
     * and nothing else. Called at the close of every container round and before an in-box
     * retry's next round, where a restart would hide the outage from the round it broke: a dead
     * guard fails the round as an infrastructure failure, and the next materialize's self-check
     * restarts it through {@link #ensureRunning()} as before (NFR-R1).
     *
     * @throws GuardUnavailableException if the guard container is stopped or missing
     * @throws DockerUnavailableException if the runtime itself is unreachable
     */
    public void probeRunning() {
        DockerResult state = inspect();
        if (live(state)) {
            return;
        }
        String guard = "egress guard for " + name.environmentKey() + " (container "
                + FactoryDockerLabels.guardName(name.name()) + ")";
        if (state.ok()) {
            throw new GuardUnavailableException(guard + " is not running");
        }
        throw new GuardUnavailableException(guard + " is missing", state.stderr());
    }

    /**
     * The proxy URL the box reaches the guard at — the image contract's stable
     * guard network alias and port ({@link ImageContract}), the alias resolvable through the task network's
     * container DNS. The alias, not the per-task container name, is what the
     * reference image bakes into JVM/Gradle proxy configs (task 9.1, D7), so
     * the self-check probes verify exactly the address baked configs will use.
     *
     * @return the guard proxy URL; never null
     */
    public String proxyUrl() {
        return GuardCommands.proxyUrl(ImageContract.current());
    }

    /**
     * The proxy environment fragment for in-box processes — both spellings, as
     * tools disagree on case. Consumed by the layered child-env allowlist as
     * factory-set variables (FR9, task 7.1).
     *
     * @return the proxy variables; never null
     */
    public Map<String, String> proxyEnvironment() {
        String url = proxyUrl();
        return Map.of("HTTP_PROXY", url, "HTTPS_PROXY", url, "http_proxy", url, "https_proxy", url);
    }

    /**
     * The structured denial findings recorded since the previous call — metadata
     * only, best-effort: an unreadable log — a failed {@code docker logs}, or a
     * daemon that is unreachable altogether — yields no findings (and a
     * warning), never a failure, since denial observability must not take a
     * healthy check or an already-finished round down (NFR-O1, NFR-R1).
     *
     * <p>Consecutive calls return disjoint slices (D3 of
     * fix-denial-report-attachment): the read carries a daemon-side {@code
     * --since} cursor that advances past the last line it saw, so a round asking
     * at its close is told its own denials and never an earlier round's again.
     * A failed read leaves the cursor where it was, so nothing is lost to a
     * transient docker outage. A read that fills its tail window is warned about
     * rather than passed off as complete: the daemon dropped the window's older
     * lines and the cursor moves past them regardless (NFR-O1).
     *
     * <p>Across processes the cursor is durable (FR5): it names the guard it was
     * read from, which outlives its lease as a kept box; since no box is entered
     * again (design D12 of harden-verification-integrity), a kept guard is read
     * through {@link KeptBox}. See {@link #restoreDenials} and {@link
     * #denialCursor()}.
     *
     * <p>The findings and the read position that stands after them come back as one
     * value (design D7 of fix-denial-attribution-durability), so the position can
     * only ever be committed together with the record carrying these findings.
     *
     * @return the denials recorded since the previous call and the position after
     *     them, capped; never null
     */
    public DenialRead readDenials() {
        return reads.read();
    }

    /**
     * The read position to commit with the attempt these denials belong to,
     * paired with the guard container it was read from (FR5). Empty until a read
     * has advanced the cursor, or when the container's id cannot be read.
     *
     * @return the current denial cursor; never null, possibly empty
     */
    public Optional<DenialCursor> denialCursor() {
        return reads.cursor();
    }

    /**
     * Offers what an earlier lease recorded (FR5, FR7): the position, applied at the
     * first read and only if it names this guard's live container — a position stamped
     * by another machine's daemon, or by a container since recreated, is dropped rather
     * than used to filter a log it does not describe — and the identities committed with
     * it, which every read merges against so a dropped position costs a merge rather
     * than a duplicated report.
     *
     * @param restoration what the branch tip records about denials already reported; never null
     */
    public void restoreDenials(DenialRestoration restoration) {
        reads.restore(restoration);
    }

    /**
     * The name of the box this guard belongs to — the same name its box, volume and network are
     * built from. Package-private and deliberately not on the public surface: its one consumer is
     * {@link SelfCheckedEnvironment}, which needs the name of the box it must keep when a
     * self-check rejects it (FR3 of polish-sandbox-forensics) and holds no other handle on it.
     */
    BoxName boxName() {
        return name.name();
    }

    /**
     * The docker seam this guard runs through — the same seam the guarded box runs through, since
     * both are built from one {@code DockerCli} per environment. Package-private for the same one
     * consumer as {@link #boxName()}: keeping a rejected box needs a runtime to stop it with.
     */
    DockerCli docker() {
        return docker;
    }

    /**
     * The guard container's declared-volume overrides, from the guard image's one inspection
     * (design D3 of add-sandbox-base-image). FR2 of fix-image-declared-volumes: the default
     * mitmproxy image declares its confdir, and a declared path left to the runtime becomes an
     * anonymous volume outliving the guard. The read-only config directory is the one destination
     * the guard mounts itself; an untrusted read takes the guard down as an infrastructure failure
     * (NFR-R1, D4).
     */
    private DeclaredVolumeOverrides guardOverrides() {
        try {
            return DeclaredVolumeOverrides.resolve(
                    ImageFacts.read(docker, guardImage), Set.of(GuardCommands.CONFIG_MOUNT));
        } catch (DockerCommandFailedException e) {
            // The lower message is already inert — composed from the carrier docker wrote (design
            // D5) — so it is folded as text and the original stays attached as the cause.
            throw new GuardUnavailableException(
                    "inspecting the egress guard image for " + name.environmentKey() + " (container "
                            + FactoryDockerLabels.guardName(name.name()) + ") failed: " + e.getMessage(),
                    e);
        }
    }

    /** The fresh-create path: run the guard on the task network, then give it its bridge leg. */
    private void create(DeclaredVolumeOverrides overrides) {
        // A new container is a new denial source: its id, and any cursor matched against it, differ.
        reads.sourceRecreated();
        // NFR-O1, design D7: the guard has no INFO creation anchor of its own — its lifecycle is
        // narrated by ensureRunning — so the override set is stated at DEBUG, where an operator
        // diagnosing a guard that lost its confdir between runs looks.
        log.debug(
                "egress guard for {} declared volumes made ephemeral: {}", name.environmentKey(), overrides.describe());
        DockerResult run = docker.run(GuardCommands.runGuard(
                name.name(),
                guardImage,
                configDir.toAbsolutePath().toString(),
                ownership.stampFor(name.name(), ObjectRole.GUARD),
                overrides,
                ImageContract.current()));
        if (!run.ok()) {
            throw new GuardUnavailableException(
                    "docker run of the egress guard for " + name.environmentKey() + " (container "
                            + FactoryDockerLabels.guardName(name.name()) + ") failed",
                    run.stderr());
        }
        DockerResult bridge = docker.run(GuardCommands.connectBridge(name.name()));
        if (!bridge.ok() && !bridge.stderr().contains("already exists")) {
            throw new GuardUnavailableException(
                    "connecting the egress guard for " + name.environmentKey() + " (container "
                            + FactoryDockerLabels.guardName(name.name()) + ") to the bridge failed",
                    bridge.stderr());
        }
    }

    /**
     * One repair sub-step's own outcome. The pass verifies its result afterwards, so a failed
     * sub-step is not by itself a failure — but when the verification then fails, this is the only
     * line saying which step did not take (FR5 of harden-logging-observability).
     */
    private void repairStep(String step, DockerResult result) {
        if (!result.ok()) {
            // throwable-not-subject: docker answered with a status, not a thrown fault.
            log.debug(
                    "egress guard repair step '{}' for {} did not succeed: {}",
                    step,
                    name.environmentKey(),
                    result.stderr().forLog());
        }
    }

    /** The one liveness inspect, shared by the converging and the probing path (design D14). */
    private DockerResult inspect() {
        return docker.run(GuardCommands.inspectGuardRunning(name.name()));
    }

    /** The one liveness predicate: the inspect answered, and the container runs. */
    private static boolean live(DockerResult state) {
        return state.ok() && running(state);
    }

    // @UntrustedParser warrant (design D11): the inspect answer becomes one boolean — is the guard
    //     container running — and no text leaves the carrier.
    private static boolean running(DockerResult state) {
        return "true".equals(state.stdout().forParsing().strip());
    }
}
