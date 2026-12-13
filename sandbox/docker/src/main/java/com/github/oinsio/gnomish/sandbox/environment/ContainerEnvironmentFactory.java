package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.app.sandboxlifecycle.LeftoverReclaim;
import com.github.oinsio.gnomish.domain.engine.DenialIdentity;
import com.github.oinsio.gnomish.domain.engine.port.DiskThresholds;
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist;
import com.github.oinsio.gnomish.sandbox.SandboxEgress;
import com.github.oinsio.gnomish.sandbox.SandboxProperties;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * The one place the installation's box equipment meets a task's inputs (design D12 of
 * make-checkpoint-gate-durable): a facade with one return type (ADR 0010), constructed with what
 * the installation decides about every box before any task exists — the operator sandbox config,
 * the timing every box operation runs on and the guard config root — whose one method takes what
 * varies per task, the run's {@link RunOwnership} among it, and builds that task's {@link
 * ContainerEnvironments}.
 *
 * <p>The split is by lifetime, not by count: an installation input has its home in the
 * constructor and a per-task input in {@link #forTask}, so a new input of either kind pressures
 * neither. The constructor gathers the installation half into one {@link BoxEquipment}, built
 * once and handed whole to every task's {@link ContainerEnvironments} (design D12 of
 * tighten-spec-contract), so no constructor down the chain takes that half as loose parameters
 * beside a task's inputs. The installation's {@link DockerCli} is created here from the timing,
 * because it is deliberately package-private — app-layer assemblies name only the
 * environment-facing types.
 *
 * <p>Implements FR17, FR19 of make-checkpoint-gate-durable; FR5, FR10 of
 * bound-subprocess-commands (the docker command bound threaded from the composition root); FR13
 * of tighten-spec-contract; FR11 of harden-verification-integrity.
 */
public final class ContainerEnvironmentFactory {

    private final BoxEquipment equipment;

    /**
     * @param sandbox the operator sandbox config: image, runtime, limits; never null
     * @param egress the operator's grant to every box, {@code factory.egress.sandbox}, admitted by
     *     every guard beside a task's executor egress (design D16 of
     *     migrate-verify-to-executor-contract); never null
     * @param timing the exec clock, the self-check pause and the docker command bound — the
     *     installation's {@code factory.docker-command-timeout}; never null
     * @param guardConfigRoot the factory-private directory guard configs render under (per
     *     environment key), never inside a working copy or scratch area; never null
     * @param thresholds the host's runtime free-space thresholds every creation is asked against
     *     (design D17 of harden-verification-integrity); never null
     */
    public ContainerEnvironmentFactory(
            SandboxProperties sandbox,
            SandboxEgress egress,
            BoxTiming timing,
            Path guardConfigRoot,
            DiskThresholds thresholds) {
        this.equipment = new BoxEquipment(
                new DockerCli(timing.dockerCommandTimeout()),
                sandbox,
                egress,
                timing,
                guardConfigRoot,
                ImageContractCheck.current(),
                new RandomBoxSuffixes(new SecureRandom()),
                new BoxHeadroom(thresholds, LeftoverReclaim.NONE));
    }

    /**
     * Builds one task's environment seam over the installation's box equipment.
     *
     * @param baseKey the sanitized task identifier keying the round environment; never blank
     * @param link the factory clone working copies are seeded from and the fetch behind {@code
     *     harvest()} (D3, FR5 of add-sandbox-core); never null
     * @param allowlist the run's layered child-env allowlist (D6, FR9 of add-sandbox-core); never
     *     null
     * @param ownership whose the run's objects are — mode, project identity, the process's instance,
     *     the task and its tenure book — asked for the stamp of every object the task creates (FR8 of
     *     add-serve-sandbox-lifecycle; design D14 as amended of harden-verification-integrity); never
     *     null
     * @param recorded the identities of the denials the task branch tip records, read at each
     *     settlement of the boxes an earlier tenure kept (design D10, D13 of
     *     fix-egress-denial-channel); never null
     * @param executorEgress the hosts the law's {@code program} executors are granted (design D10 of
     *     define-executor-contract), admitted by every box guard of this task beside the operator's
     *     {@code factory.egress.sandbox}; never null, may be empty
     * @param reclaim the run's disposal of its own unowned leftovers, asked by a creation that found
     *     too little free space before it reads again (design D17 of harden-verification-integrity);
     *     never null
     * @return the per-task environment seam; never null
     */
    public ContainerEnvironments forTask(
            String baseKey,
            BoxGitLink link,
            ChildEnvAllowlist allowlist,
            RunOwnership ownership,
            Supplier<Set<DenialIdentity>> recorded,
            List<String> executorEgress,
            LeftoverReclaim reclaim) {
        return new ContainerEnvironments(
                equipment.reclaimingThrough(reclaim), baseKey, link, allowlist, ownership, recorded, executorEgress);
    }
}
