package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist;
import com.github.oinsio.gnomish.sandbox.DenialRestoration;
import java.util.List;
import java.util.function.Supplier;

/**
 * The per-task construction seam for guarded container environments (the
 * sandbox integration pass of add-sandbox-core): one place that assembles a
 * {@link ContainerTaskExecutionEnvironment} with its {@link EgressGuard} and
 * mandatory {@link EnvironmentSelfCheck}, wrapped as a {@link
 * SelfCheckedEnvironment} so a materialized-but-unchecked box is impossible by
 * construction (FR8, D5).
 *
 * <p>One task uses up to three box roles — the round box, the fresh judge box (D9) and the
 * verification box (FR13) — each with its own environment key ({@code <key>}, {@code <key>-j},
 * {@code <key>-v}), the value its objects' task label carries. Every box's object names are built
 * from a {@link BoxName} its materialize mints — the task key, the role and a suffix minted once
 * (design D12 of harden-verification-integrity) — so no two boxes share a name and each gets its
 * own network, volume, container and guard.
 *
 * <p>Every object every role creates carries the ownership mode and project identity this seam
 * was built with (FR2, FR8 of add-serve-sandbox-lifecycle) — the caller decides them once, at
 * construction, never per creation call.
 *
 * <p>Built by {@link ContainerEnvironmentFactory#forTask}, the one production construction
 * (design D12 of make-checkpoint-gate-durable).
 *
 * <p>Implements FR3, FR8, FR13, D5, D9 of add-sandbox-core; FR2, FR8 of
 * add-serve-sandbox-lifecycle; FR17, FR19 of make-checkpoint-gate-durable; FR18, FR22 of
 * supervise-daemon-loops-and-embed-dashboard; FR13 of tighten-spec-contract; FR9 of
 * harden-verification-integrity.
 */
public final class ContainerEnvironments {

    private final BoxEquipment equipment;
    private final String baseKey;
    private final ContainerEnvironmentBuilder builder;
    private final Supplier<DenialRestoration> restoration;

    /**
     * Takes the installation's box equipment whole beside this task's own inputs (design D12 of
     * tighten-spec-contract): a relay for the equipment — it reads the docker seam and the timing
     * itself and hands the whole value to the per-role {@link ContainerEnvironmentBuilder} it
     * builds, so the builder and this seam can never hold two different installations.
     *
     * @param equipment the installation's box equipment every role is built with; never null
     * @param baseKey the sanitized task identifier keying the round environment; never blank
     * @param link the factory clone the boxes are seeded from and the fetch back into it; never null
     * @param allowlist the run's layered child-env allowlist (D6, FR9 of add-sandbox-core); never
     *     null
     * @param projectId the project identity stamped beside the ownership mode on every object this
     *     task creates (FR8 of add-serve-sandbox-lifecycle); never blank
     * @param restoration what the task branch tip records about denials already reported, read
     *     afresh each time a round environment is built (design D11 of
     *     make-checkpoint-gate-durable); never null
     * @param executorEgress the hosts the law's {@code program} executors are granted (design D10 of
     *     define-executor-contract), admitted by every box guard of this task beside the operator's
     *     egress allowlist; never null, may be empty
     */
    ContainerEnvironments(
            BoxEquipment equipment,
            String baseKey,
            BoxGitLink link,
            ChildEnvAllowlist allowlist,
            String projectId,
            Supplier<DenialRestoration> restoration,
            List<String> executorEgress) {
        this.equipment = equipment;
        this.baseKey = baseKey;
        this.builder = new ContainerEnvironmentBuilder(equipment, link, allowlist, projectId, executorEgress);
        this.restoration = restoration;
    }

    /**
     * The installation's box timing this task's environments run on (design D22 of
     * supervise-daemon-loops-and-embed-dashboard): the run that owns this seam reads its time
     * equipment here — for its lifecycle store, its first push and its round source — instead of
     * building one of its own, so a run and its boxes measure on one time source. A plain
     * accessor: the timing carries no authority, only the root's time equipment and the docker
     * command bound.
     *
     * @return the box timing; never null
     */
    public BoxTiming timing() {
        return equipment.timing();
    }

    /**
     * The ownership mode stamped on every Docker object this seam creates (FR2 of
     * add-serve-sandbox-lifecycle) — {@code TRACKED} for the claim-backed entry points ({@code
     * take}, {@code serve}), {@code MANUAL} for {@code gnomish run}. Exposed so a daemon-free spec
     * can assert which label a composition root's wiring actually carries, without materializing
     * an object to read it back off a live daemon.
     *
     * @return the ownership mode every object of this task is labelled with; never null
     */
    public OwnershipMode ownershipMode() {
        return equipment.ownershipMode();
    }

    /**
     * The round-box environment for this task's key; self-checked on every materialize (FR8).
     *
     * <p>Every round environment is born carrying what the branch tip records about denials
     * already reported (FR17, design D11 of make-checkpoint-gate-durable): the guard container
     * outlives the process that created it, so a box reattaching to a surviving one continues the
     * denial delta from the position its last attempt committed instead of replaying the
     * container's whole log onto this round (FR5 of fix-denial-report-attachment), and merges a
     * full re-read against the recorded identities when that position cannot be used (FR7 of
     * fix-denial-attribution-durability). The offer is read as the box is built — first open,
     * segment boundary and resume reattach alike — so there is no later step a caller could run
     * out of order.
     *
     * <p>Offered to the round environment alone. The committed position and identities name the
     * round box's guard container, and only the round box can ever reattach to it; a judge or
     * verification box is a different key with a guard of its own, so the offer could never
     * apply there — while consuming it would cost that box a rejection: an INFO line about a
     * foreign source and, where the branch records denials, a synthetic "denials may be lost"
     * marker in that box's own findings.
     */
    public SelfCheckedEnvironment roundEnvironment() {
        SelfCheckedEnvironment round = builder.build(baseKey, ObjectRole.MAIN_BOX);
        round.restoreDenials(restoration.get());
        return round;
    }

    /** A fresh judge-box environment ({@code <key>-j}, D9), pinned by its caller at the attempt commit. */
    public SelfCheckedEnvironment judgeEnvironment() {
        return builder.build(baseKey, ObjectRole.JUDGE);
    }

    /** A fresh verification-box environment ({@code <key>-v}, FR13) for {@code verify-in: fresh-box}. */
    public SelfCheckedEnvironment verificationEnvironment() {
        return builder.build(baseKey, ObjectRole.VERIFICATION);
    }

    /**
     * A fresh verification-box environment ({@code <key>-v}) for one request of a {@code program}
     * verdict check (design D6, D11 as amended 2026-11-14 of migrate-verify-to-executor-contract):
     * its guard admits the operator's {@code factory.egress.sandbox} and {@code grant}, the hosts the
     * law grants that one executor, and no other executor's.
     *
     * @param grant the executor's granted hosts, in the guard's spelling; never null, may be empty
     * @return the environment, pinned by its caller at the attempt commit; never null
     */
    public SelfCheckedEnvironment verificationEnvironment(List<String> grant) {
        return builder.buildGranted(baseKey, ObjectRole.VERIFICATION, grant);
    }

    /** The sanitized key of the round environment, for keep/dispose bookkeeping. */
    public String baseKey() {
        return baseKey;
    }

    /**
     * Testing seam (FR9): whether {@code credentialEnvVar} is excluded from this environment's
     * composed child-env allowlist — the observable proof that construction wired a credential
     * name into scrubbing, without a spec reaching into the private {@link ChildEnvAllowlist}
     * construction state to check it.
     */
    public boolean scrubsCredential(String credentialEnvVar) {
        return builder.scrubsCredential(credentialEnvVar);
    }

    /**
     * Keep semantics for an ended task (FR6, git-task-persistence "Worktree
     * lifecycle"): the round container is stopped so no gnome process keeps
     * executing, while volume and network remain for salvage and resume. The containers are
     * found by the round key's labels, never by a computed name ({@link KeyedBoxListing}, the
     * bridge task 2.3 of harden-verification-integrity replaces with {@code KeptBox}).
     */
    public void stopKeeping() {
        new ContainerEnvironmentKeeper(equipment.docker()).stopKeeping(baseKey);
    }

    /**
     * Disposes whatever objects exist for this task's round key — including a
     * kept environment left by a previous (possibly dead) factory instance that
     * no live lease holds ({@code --discard-work}, FR6): container, volume, and
     * network go together, so the next materialize seeds a fresh clone from the
     * branch instead of reattaching to the surviving volume. The objects are found by the
     * round key's labels ({@link KeyedBoxListing}, the same bridge as {@link #stopKeeping()}).
     */
    public void disposeExisting() {
        new ContainerEnvironmentDisposal(equipment.docker()).dispose(baseKey);
    }
}
