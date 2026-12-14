package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.adapter.git.BestEffortClosingPush;
import com.github.oinsio.gnomish.app.port.git.RevocationLeftovers;
import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.sandbox.environment.ContainerEnvironments;
import java.nio.file.Path;
import java.util.List;

/**
 * What a container run does with the leftovers of a round no record closed: the boxes an earlier
 * tenure kept, which a resume salvages, releases or disposes (design D20, D22 of
 * harden-verification-integrity), and the run's own live box, which the revocation stop salvages
 * (FR15 of add-tracker-port). Every removal of a kept box ends in the {@link KeptGuardDenialsStep}
 * (design D16 of fix-egress-denial-channel); every salvage is pushed best-effort here, since a
 * harvested salvage commit is a closing commit whose register travels with the branch (design D13
 * of tighten-spec-contract) and no lifecycle decorator owns its push.
 *
 * <p>Implements FR6 of add-sandbox-core; FR15 of add-tracker-port; FR16, FR17 of
 * fix-egress-denial-channel.
 */
final class ContainerLeftovers {

    private final ContainerEnvironments environments;
    private final String branch;
    private final ContainerSalvage salvage;
    private final KeptGuardDenialsStep settlement;
    private final ContainerTipReader reader;
    private final BestEffortClosingPush push;
    private final Path cloneDir;

    ContainerLeftovers(
            ContainerEnvironments environments,
            String branch,
            ContainerSalvage salvage,
            KeptGuardDenialsStep settlement,
            ContainerTipReader reader,
            BestEffortClosingPush push,
            Path cloneDir) {
        this.environments = environments;
        this.branch = branch;
        this.salvage = salvage;
        this.settlement = settlement;
        this.reader = reader;
        this.push = push;
        this.cloneDir = cloneDir;
    }

    /**
     * The resume's salvage: every round box an earlier tenure left has its leftovers committed by
     * the unchanged salvage script and its {@code HEAD} harvested in a salvage helper over its
     * volume, the factory writes the salvage commit from that content, then the helper is disposed,
     * and the box with it only when its content is on the branch — no live box asked for.
     */
    void salvageKept(String taskId) {
        settlement.settle(environments.salvageKept(
                branch, helper -> salvage.over(helper).salvageHarvested(taskId).settled()));
        // A landed salvage commit is a closing commit, already landed with its register (design
        // D13 of tighten-spec-contract, D21); either way the clone's two refs go as they are.
        push.pushBestEffort(cloneDir, taskId);
    }

    /** The kept boxes released unsalvaged over an interrupted verification, their denials handed back. */
    List<Denial> releaseKept() {
        return settlement.handOver(environments.releaseKept());
    }

    /** Disposes a kept environment left by a previous instance ({@code --discard-work}, FR6). */
    void disposeKept() {
        settlement.settle(environments.disposeExisting());
    }

    /**
     * The tracker-take revocation salvage protocol (FR15 of add-tracker-port), its leftovers settled
     * by the one no-salvage rule (design D22 of migrate-verify-to-executor-contract): a salvage in the
     * live box only while it runs, and after its stop a push with no salvage (design D13 as amended).
     *
     * <p>A daemon-free spec observes both effects on the arm with no running box ({@code
     * ContainerRunSupportSpec}: the leftovers' verdict and the push to origin); the salvage in a live
     * box is exercised end to end by {@code ContainerLifecycleCoverageGapsE2ESpec}.
     */
    RevocationLeftovers settleRevocation(String taskId) {
        RevocationLeftovers leftovers =
                NoSalvageOverVerification.inLiveBox(salvage.live(), reader.pendingVerification(), taskId);
        push.pushBestEffort(cloneDir, taskId);
        return leftovers;
    }
}
