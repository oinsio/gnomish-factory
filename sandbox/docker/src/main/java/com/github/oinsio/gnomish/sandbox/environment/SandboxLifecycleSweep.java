package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.app.git.ProjectScope;
import com.github.oinsio.gnomish.app.sandboxlifecycle.OwnershipPass;
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepOwnership;
import com.github.oinsio.gnomish.app.sandboxlifecycle.SweepVerdictListener;
import com.github.oinsio.gnomish.app.serve.TaskEnvironmentDisposal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The shared sweep-lifecycle decision-matrix evaluator (`sandbox-lifecycle`, design D1/D2/D6):
 * ownership × role × state per object, the minimum-age guard, and project scoping at listing.
 * Every entry point (`run`, `take`, `serve`) evaluates through this one component and differs
 * only in the injected {@link SweepVerdictListener} sink.
 *
 * <p>A runtime outage — or any listing that could not be obtained — aborts the whole pass with
 * {@link DockerUnavailableException}: the objects are not enumerable, so nothing is touched and
 * nothing is logged per-object. Fail-closed is the point: a half-read world would judge live
 * objects to be remnants (NFR-R1). The exception reaches the caller rather than being swallowed
 * here, so an aborted pass completes NO tick — a daemon outage must not publish an empty tally as
 * a healthy zero-work tick, which would reset the skipped-tick run length and hide a permanent
 * outage from both the tick-overdue and consecutive-skipped alerts (NFR-O3). Every caller treats
 * it as an infrastructure failure that never blocks the run. Ownership is asked only of {@code
 * tracked} objects, after every listing (design D15 of harden-verification-integrity), so the
 * tenure book and the tracker listing are read after the objects they protect were listed — {@code
 * manual} objects are governed by age alone and need no tracker at all (FR7).
 *
 * <p>Implements FR4, FR5, FR7, FR8, FR9, NFR-C1, NFR-R1, NFR-R2, NFR-S2 of
 * add-serve-sandbox-lifecycle; FR3 of normalize-project-identity-url.
 */
public final class SandboxLifecycleSweep {

    private final SandboxLifecycleObjectReader reader;
    private final SandboxLifecycleDecision decision;

    SandboxLifecycleSweep(DockerCli docker, TaskEnvironmentDisposal disposal, SweepVerdictListener listener) {
        this.reader = new SandboxLifecycleObjectReader(docker);
        this.decision = new SandboxLifecycleDecision(docker, disposal, listener);
    }

    /**
     * The production entry point for {@code application}/{@code bootstrap} code (task 4.x of
     * add-serve-sandbox-lifecycle): {@link DockerCli} and {@link ContainerEnvironmentDisposal} are
     * deliberately package-private (the same "app-layer names only the environment-facing types"
     * discipline as {@link ContainerEnvironmentFactory#forTask}), so this static factory is the only way
     * to obtain a usable evaluator from outside this package.
     *
     * @param listener the verdict sink; never null
     * @param dockerCommandTimeout the hard bound on each {@code docker} command the pass issues —
     *     the installation's {@code factory.docker-command-timeout}, threaded from the composition
     *     root because {@link DockerCli} is not nameable outside this package (FR5, FR10, design D8
     *     of bound-subprocess-commands); never null
     * @return a sweep over the real {@code docker} binary; never null
     */
    public static SandboxLifecycleSweep create(SweepVerdictListener listener, Duration dockerCommandTimeout) {
        DockerCli docker = new DockerCli(dockerCommandTimeout);
        return new SandboxLifecycleSweep(docker, new ContainerEnvironmentDisposal(docker), listener);
    }

    /**
     * Evaluates every factory-labelled object of this project and acts on it (`sandbox-lifecycle`).
     *
     * @param scope this factory's own project identities — objects of any other project are
     *     excluded at listing (FR8); the stamped identity, plus the legacy alias while objects
     *     created before URL normalization may still carry it (FR3 of
     *     normalize-project-identity-url); never null
     * @param ownership where the tracked objects' ownership comes from, asked once, after the
     *     objects are listed (design D15 of harden-verification-integrity); never null
     * @param now the instant every object's age is measured against; never null
     * @param thresholds the minimum/reap/manual-running-stop durations; never null
     */
    public void evaluate(
            ProjectScope scope, SweepOwnership ownership, Instant now, SandboxLifecycleThresholds thresholds) {
        var listing = new ScopedObjectListing(reader, scope);
        List<ListedDockerObject> containers =
                listing.list(ObjectKind.CONTAINER, DockerLifecycleCommands::listFactoryContainersWithLabels);
        List<ListedDockerObject> volumes =
                listing.list(ObjectKind.VOLUME, DockerLifecycleCommands::listFactoryVolumesWithLabels);
        List<ListedDockerObject> networks =
                listing.list(ObjectKind.NETWORK, DockerLifecycleCommands::listFactoryNetworksWithLabels);
        listing.reportLegacyObjects();
        Set<String> mainBoxKeysWithContainer = mainBoxKeys(containers);
        // After every listing, never before: an object created while the pass listed carries an
        // epoch the book still holds when it is read here (ADR 0021, decisions 5 and 7).
        OwnershipPass ownershipPass = ownership.afterListing(thresholds.minimumAge());

        containers.forEach(o -> evaluateContainer(o, ownershipPass, now, thresholds, mainBoxKeysWithContainer));
        volumes.forEach(o -> evaluateRemnant(o, ownershipPass, now, thresholds, mainBoxKeysWithContainer));
        networks.forEach(o -> evaluateRemnant(o, ownershipPass, now, thresholds, mainBoxKeysWithContainer));
    }

    private Set<String> mainBoxKeys(List<ListedDockerObject> containers) {
        return containers.stream()
                .map(SandboxLifecycleClassification::of)
                .filter(c -> c != null && c.role() == ObjectRole.MAIN_BOX)
                .map(SandboxLifecycleClassification::environmentKey)
                .collect(Collectors.toUnmodifiableSet());
    }

    private void evaluateContainer(
            ListedDockerObject object,
            OwnershipPass ownershipPass,
            Instant now,
            SandboxLifecycleThresholds thresholds,
            Set<String> mainBoxKeysWithContainer) {
        SandboxLifecycleClassification c = SandboxLifecycleClassification.of(object);
        if (c == null) {
            return;
        }
        // An unreadable inspect used to drop the object out of the pass without a trace; it now
        // gets the one verdict that says so (`sandbox-lifecycle` "Unreadable object still gets a
        // verdict", FR12 of harden-logging-observability).
        reader.containerTiming(object.name())
                .ifPresentOrElse(
                        timing -> decision.decideContainer(
                                object, c, timing, ownershipPass, now, thresholds, mainBoxKeysWithContainer),
                        () -> decision.skipUnreadable(object, c, "container timing could not be read"));
    }

    private void evaluateRemnant(
            ListedDockerObject object,
            OwnershipPass ownershipPass,
            Instant now,
            SandboxLifecycleThresholds thresholds,
            Set<String> mainBoxKeysWithContainer) {
        SandboxLifecycleClassification c = SandboxLifecycleClassification.of(object);
        if (c == null) {
            return;
        }
        if (c.role() == ObjectRole.MAIN_BOX && mainBoxKeysWithContainer.contains(c.environmentKey())) {
            return; // governed entirely by its container's own verdict (design D2)
        }
        List<String> inspectArgv = object.kind() == ObjectKind.VOLUME
                ? DockerLifecycleCommands.inspectVolumeCreatedAt(object.name())
                : DockerLifecycleCommands.inspectNetworkCreatedAt(object.name());
        reader.createdAt(object.name(), inspectArgv)
                .ifPresentOrElse(
                        createdAt -> decision.decideRemnant(object, c, createdAt, ownershipPass, now, thresholds),
                        () -> decision.skipUnreadable(object, c, "creation time could not be read"));
    }
}
