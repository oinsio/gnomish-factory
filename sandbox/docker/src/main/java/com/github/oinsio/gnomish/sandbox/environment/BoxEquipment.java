package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.app.sandboxlifecycle.LeftoverReclaim;
import com.github.oinsio.gnomish.sandbox.SandboxEgress;
import com.github.oinsio.gnomish.sandbox.SandboxProperties;
import java.nio.file.Path;

/**
 * The installation's box equipment, one value (design D12 of tighten-spec-contract, finding F82):
 * what the installation decides about every box before any task exists — the docker subprocess
 * seam, the operator sandbox config and egress grant, the box timing, the guard config root and
 * the image contract check every box image must pass (design D3 of add-sandbox-base-image). The
 * ownership mode is not the installation's: it travels with the run's {@link RunOwnership} (design
 * D14 as amended of harden-verification-integrity).
 * {@link ContainerEnvironmentFactory} builds it once; {@link ContainerEnvironments}, {@link
 * ContainerEnvironmentBuilder} and {@link ContainerTaskExecutionEnvironment} take it whole beside
 * a task's own inputs (the key, the box git link, the child-env allowlist, the run's ownership),
 * so no constructor of the round-environment chain takes the installation's equipment as loose
 * parameters next to a task's.
 *
 * <p>It owns the two projections every box built from it shares, so no consumer composes them
 * on its own: the container settings and a role's guard config directory.
 *
 * <p>Implements FR20 of make-checkpoint-gate-durable; FR13 of tighten-spec-contract; FR5 of
 * add-sandbox-base-image; FR9 of harden-verification-integrity.
 *
 * @param docker the docker subprocess seam every box of the installation runs on; never null
 * @param sandbox the operator sandbox config: image, runtime, limits, guard image; never null
 * @param egress the operator's grant to every box, {@code factory.egress.sandbox} (design D16 of
 *     migrate-verify-to-executor-contract), which the guard admits and the self-check dials; never
 *     null
 * @param timing the exec clock, the self-check pause and the docker command bound; never null
 * @param guardConfigRoot the factory-private directory guard configs render under (per
 *     environment key), never inside a working copy or scratch area; never null
 * @param imageContract the check of the sandbox image's contract label against the contract and
 *     the product version this factory was built with (FR5 of add-sandbox-base-image); never null
 * @param suffixes where the suffix of every box name of the installation is minted, once per
 *     creation (design D12 of harden-verification-integrity); never null
 * @param headroom the free-space ask before every creation: the host's thresholds and the run's
 *     leftover reclaim (design D17 of harden-verification-integrity); never null
 */
record BoxEquipment(
        DockerCli docker,
        SandboxProperties sandbox,
        SandboxEgress egress,
        BoxTiming timing,
        Path guardConfigRoot,
        ImageContractCheck imageContract,
        BoxSuffixes suffixes,
        BoxHeadroom headroom) {

    /**
     * This equipment with {@code reclaim} as the run's disposal of its own unowned leftovers (design
     * D17 of harden-verification-integrity), which {@link ContainerEnvironmentFactory#forTask} hands
     * every task's environments.
     */
    BoxEquipment reclaimingThrough(LeftoverReclaim reclaim) {
        return new BoxEquipment(
                docker,
                sandbox,
                egress,
                timing,
                guardConfigRoot,
                imageContract,
                suffixes,
                headroom.reclaimingThrough(reclaim));
    }

    /**
     * The container settings every box of the installation runs with. Built on each call, so an
     * installation without a configured image fails here — when a box is built — and never at
     * construction (host-only installations build no box).
     *
     * @return the image, runtime, limits and disk-quota opt-in; never null
     * @throws IllegalStateException when {@code factory.sandbox.image} is unset
     */
    TaskContainerSettings containerSettings() {
        return new TaskContainerSettings(
                sandbox.image(), sandbox.runtime(), sandbox.limits(), sandbox.enforceDiskQuota());
    }

    /**
     * The directory one environment key's guard config renders under.
     *
     * @param key the environment key ({@code <key>}, {@code <key>-j} or {@code <key>-v})
     * @return the key's directory under the guard config root; never null
     */
    Path guardConfig(String key) {
        return guardConfigRoot.resolve(key);
    }
}
