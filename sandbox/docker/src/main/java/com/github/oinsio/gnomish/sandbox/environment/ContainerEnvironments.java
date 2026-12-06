package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.domain.engine.RoundToken;
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskProbe;
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist;
import com.github.oinsio.gnomish.sandbox.DenialRestoration;
import java.util.List;
import java.util.function.Supplier;

/**
 * The per-task construction seam for guarded container environments (the sandbox integration
 * pass of add-sandbox-core): one place that assembles a {@link ContainerTaskExecutionEnvironment}
 * with its {@link EgressGuard} and mandatory {@link EnvironmentSelfCheck}, wrapped as a {@link
 * SelfCheckedEnvironment} so a materialized-but-unchecked box is impossible by construction (FR8, D5).
 *
 * <p>One task creates boxes in three roles — the round box, the verification box, for an attempt's
 * command checks and for each {@code program} request, and the judge box, for each {@code judge}
 * request (design D11, D14 of harden-verification-integrity) — each created for what it serves (a
 * round's token, an attempt commit), each with its own environment key ({@code <key>}, {@code
 * <key>-v}, {@code <key>-j}), the value its objects' task label carries. Every box's object names are built
 * from a {@link BoxName} its materialize mints — the task key, the role and a suffix minted once
 * (design D12 of harden-verification-integrity) — so no two boxes share a name and each gets its
 * own network, volume, container and guard.
 *
 * <p>Every object every role creates carries the stamp the run's {@link RunOwnership} gives it as
 * it is created (FR2, FR8 of add-serve-sandbox-lifecycle; design D14 as amended of
 * harden-verification-integrity) — the caller decides the ownership once, at construction; the
 * epoch of a {@code tracked} stamp is read from the tenure book at each creation.
 *
 * <p>Built by {@link ContainerEnvironmentFactory#forTask}, the one production construction (design
 * D12 of make-checkpoint-gate-durable). Implements FR3, FR8, FR13, D5, D9 of add-sandbox-core; FR2, FR8 of
 * add-serve-sandbox-lifecycle; FR17, FR19 of make-checkpoint-gate-durable; FR18, FR22 of
 * supervise-daemon-loops-and-embed-dashboard; FR13 of tighten-spec-contract; FR9 of
 * harden-verification-integrity; FR15 (the run's free-space probe).
 */
public final class ContainerEnvironments {

    private final BoxEquipment equipment;
    private final RunOwnership ownership;
    private final String baseKey;
    private final ContainerEnvironmentBuilder builder;
    private final Supplier<DenialRestoration> restoration;
    private final KeptBoxSettlement settlement;

    /**
     * Takes the installation's box equipment whole beside this task's own inputs (design D12 of
     * tighten-spec-contract), a relay to the per-role {@link ContainerEnvironmentBuilder} and the
     * {@link KeptBoxSettlement}, so neither can hold another installation.
     *
     * @param equipment the installation's box equipment every role is built with; never null
     * @param baseKey the sanitized task identifier keying the round environment; never blank
     * @param link the factory clone the boxes are seeded from and the fetch back into it; never null
     * @param allowlist the run's layered child-env allowlist (D6, FR9 of add-sandbox-core); never
     *     null
     * @param ownership whose the run's objects are, asked for every object's stamp; never null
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
            RunOwnership ownership,
            Supplier<DenialRestoration> restoration,
            List<String> executorEgress) {
        this.equipment = equipment;
        this.ownership = ownership;
        this.baseKey = baseKey;
        this.builder = new ContainerEnvironmentBuilder(equipment, link, allowlist, ownership, executorEgress);
        this.restoration = restoration;
        this.settlement = new KeptBoxSettlement(equipment, ownership, baseKey, link, restoration);
    }

    /**
     * The installation's box timing (design D22 of supervise-daemon-loops-and-embed-dashboard): the
     * run reads its time equipment here — for its lifecycle store, its first push and its round
     * source — so a run and its boxes measure on one time source. It carries no authority.
     */
    public BoxTiming timing() {
        return equipment.timing();
    }

    /**
     * The ownership mode stamped on every Docker object this seam creates (FR2 of
     * add-serve-sandbox-lifecycle) — {@code TRACKED} for {@code take}/{@code serve}, {@code MANUAL}
     * for {@code gnomish run} — for a daemon-free spec of a composition root's wiring; never null.
     */
    public OwnershipMode ownershipMode() {
        return ownership.mode();
    }

    /**
     * The round-box environment for this task's key; self-checked on every materialize (FR8).
     *
     * <p>Every round environment is born carrying what the branch tip records about denials
     * already reported (FR17, design D11 of make-checkpoint-gate-durable): its guard merges every
     * read against the recorded identities (FR7 of fix-denial-attribution-durability), and a
     * committed position applies only to the guard it names (FR5 of fix-denial-report-attachment)
     * — since a box is never entered again (design D12 of harden-verification-integrity), that is
     * the guard of a kept box, which a resume reads through {@link #salvageKept} or {@link
     * #releaseKept}; a position naming a guard read there is dropped from the offer, since that
     * source is read, not lost (design D20). The offer is read as the box is built, so there is no
     * later step a caller could run out of order.
     *
     * <p>Offered to the round environment alone: the committed position and identities name a round
     * box's guard, so a verification box consuming it would only report a foreign source.
     * The box is created for the round {@code served} names (design D11 of harden-verification-integrity), whose
     * token its objects carry as the served label (D14 as amended).
     */
    public SelfCheckedEnvironment roundEnvironment(RoundToken served) {
        SelfCheckedEnvironment round = builder.buildServing(baseKey, ObjectRole.MAIN_BOX, served.commit());
        round.restoreDenials(settlement.offer(restoration.get()));
        return round;
    }

    /**
     * A fresh verification-box environment ({@code <key>-v}) for an attempt's command checks (design
     * D11 of harden-verification-integrity), serving the attempt commit {@code served} (D14 as amended).
     */
    public SelfCheckedEnvironment verificationEnvironment(String served) {
        return builder.buildServing(baseKey, ObjectRole.VERIFICATION, served);
    }

    /**
     * A fresh verification-box environment ({@code <key>-v}) for one request of a {@code program}
     * verdict check (design D6, D11 as amended 2026-11-14 of migrate-verify-to-executor-contract):
     * its guard admits the operator's {@code factory.egress.sandbox} and that executor's {@code grant}.
     *
     * @param served the attempt commit the box is created at, its served label (D14 as amended); never blank
     * @param grant the executor's granted hosts, in the guard's spelling; never null, may be empty
     * @return the environment, pinned by its caller at the attempt commit; never null
     */
    public SelfCheckedEnvironment verificationEnvironment(String served, List<String> grant) {
        return builder.buildGranted(baseKey, ObjectRole.VERIFICATION, served, grant);
    }

    /**
     * {@link #verificationEnvironment(String, List)} for one request of a {@code judge} verdict
     * check: a judge-box environment ({@code <key>-j}), every object stamped with the judge role
     * (FR11 of harden-verification-integrity; design D14).
     */
    public SelfCheckedEnvironment judgeEnvironment(String served, List<String> grant) {
        return builder.buildGranted(baseKey, ObjectRole.JUDGE, served, grant);
    }

    /** This run's free-space probe, the engine's failed-round gate asks (D17 as amended 2026-12-04). */
    public RuntimeDiskProbe diskProbe() {
        return new RunDiskProbe(equipment, ownership, baseKey);
    }

    /** The sanitized key of the round environment, for keep/dispose bookkeeping. */
    public String baseKey() {
        return baseKey;
    }

    /** Testing seam (FR9): whether {@code credentialEnvVar} is scrubbed from the composed allowlist. */
    public boolean scrubsCredential(String credentialEnvVar) {
        return builder.scrubsCredential(credentialEnvVar);
    }

    /**
     * Keep semantics for an ended task (FR6, git-task-persistence "Worktree lifecycle"): every round
     * container of the task is stopped, volume and network kept — a box an earlier, dead run left
     * running included — each found by its stamp as a {@link KeptBox} (design D12).
     */
    public void stopKeeping() {
        settlement.stopAll();
    }

    /**
     * The resume's settlement of the round boxes an earlier tenure of this task left (design D20 of
     * harden-verification-integrity): each — a container still running stopped first — has its guard
     * read once from the recorded cursor, its un-harvested work salvaged by {@code work} in a salvage
     * helper over its volume, and is then disposed with the helper. Never a box this tenure created.
     *
     * {@code branch} is the task branch the kept boxes hold, {@code work} the salvage the helper
     * runs; an unreachable runtime throws {@code ContainerRuntimeUnavailableException}.
     */
    public void salvageKept(String branch, KeptWorkSalvage work) {
        settlement.salvage(branch, work);
    }

    /** {@link #salvageKept} without the salvage (design D22 of migrate-verify-to-executor-contract). */
    public void releaseKept() {
        settlement.release();
    }

    /**
     * Disposes every box of this task's round key in the project, a kept one a dead instance left
     * included ({@code --discard-work}, FR6), each found by its stamp as a {@link KeptBox}.
     */
    public void disposeExisting() {
        settlement.disposeAll();
    }
}
