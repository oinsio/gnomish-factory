package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.condition.ConditionWiring;
import com.github.oinsio.gnomish.app.condition.DeclaredExecutors;
import com.github.oinsio.gnomish.app.condition.ProviderConditions;
import com.github.oinsio.gnomish.app.condition.ProviderHoldRecorder;
import com.github.oinsio.gnomish.app.condition.ProviderHoldTexts;
import com.github.oinsio.gnomish.app.port.git.TaskGit;
import com.github.oinsio.gnomish.app.port.pipeline.PipelineSource;
import com.github.oinsio.gnomish.app.port.run.ProviderHoldLine;
import com.github.oinsio.gnomish.app.port.tracker.ConditionTracker;
import com.github.oinsio.gnomish.app.project.RegisteredClone;
import com.github.oinsio.gnomish.app.sandboxlifecycle.BoxOwnership;
import com.github.oinsio.gnomish.app.take.AbortFuse;
import com.github.oinsio.gnomish.app.take.AbortHandler;
import com.github.oinsio.gnomish.domain.engine.port.EngineEventListener;
import com.github.oinsio.gnomish.status.CompositeEngineEventListener;
import com.github.oinsio.gnomish.status.PickupHolder;
import java.time.InstantSource;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;

/**
 * Builds the {@link SlotWiring} of a tracker-driven command once its tracker is provisioned: the
 * equipment {@code take} and {@code serve} share, held as fields, and the one construction both
 * used to spell by hand (design D9 of collapse-composition-roots). An abstract factory — fixed
 * fields, one method, one return type — and named as one; it has no accessor, so a command holds
 * it only to build a wiring, never to read a member back out.
 *
 * <p>Each command passes what is its own: {@code take} its bound tracker and git, {@code serve}
 * its bound tracker derived over the health-wrapped tracker and its outage-decorated git. The
 * abort handler is built over {@link BoundTracker#tracker()}, so it writes to the same tracker the
 * slot claims through by construction, and over the clock of the slot's own assembly, so the abort
 * stamp, the terminal-write retry {@link SlotWiring#terminalWriteRetry()} derives and every resume
 * stamp read one time source: the factory takes no time of its own, so no caller can hand it a
 * second one (task 3.9 of supervise-daemon-loops-and-embed-dashboard).
 *
 * <p>Every wiring it builds carries the process's one {@link PickupHolder}, joined to the slot's
 * listener composite ahead of the command's own listener, so the holder sees every engine event of
 * every slot (design D3 of fix-untruthful-operator-reports).
 *
 * <p>Implements FR1 of collapse-composition-roots; FR1 of introduce-slot-wiring; FR9 of
 * add-project-registry; FR5, FR8, FR13, NFR-R1 of add-subscription-limit-gate; FR5, FR8 of
 * fix-untruthful-operator-reports.
 */
final class SlotWiringFactory {

    private final RunAssembly assembly;
    private final ObjectProvider<RegisteredClone> resolvedClone;
    private final String taskIdMdcKey;
    private final ContainerTakeSupport containerTakeSupport;
    private final PipelineSource pipelineSource;
    private final ProviderHoldTexts holdTexts;
    private final PickupHolder pickups;

    /**
     * @param assembly the plain run assembly the wiring's copy is derived from; its time equipment
     *     is the slot's one time (the abort stamp, the terminal-write retry, every resume stamp)
     * @param resolvedClone the registered clone the slots work in, read when a wiring is built:
     *     its bean exists only once the configuration loader resolved a project (D9 of
     *     add-project-registry)
     * @param taskIdMdcKey the MDC key the task id is bound under while a slot works a task
     * @param containerTakeSupport the container-mode seam of the take chain
     * @param pipelineSource the source the startup definition came from, which every fresh claim
     *     reads its task tier through (FR13 of add-base-ref-resolution)
     * @param holdLine the renderer of a provider hold's facts over the operator's zone, which the
     *     condition task's text and the held task's note are rendered with (UX1, NFR-O2 of
     *     add-subscription-limit-gate)
     * @param pickups the process's one pickup holder, which every wiring's engine runs fan into and
     *     its claims clear (design D3 of fix-untruthful-operator-reports)
     */
    SlotWiringFactory(
            RunAssembly assembly,
            ObjectProvider<RegisteredClone> resolvedClone,
            String taskIdMdcKey,
            ContainerTakeSupport containerTakeSupport,
            PipelineSource pipelineSource,
            ProviderHoldLine holdLine,
            PickupHolder pickups) {
        this.assembly = assembly;
        this.resolvedClone = resolvedClone;
        this.taskIdMdcKey = taskIdMdcKey;
        this.containerTakeSupport = containerTakeSupport;
        this.pipelineSource = pipelineSource;
        this.holdTexts = new ProviderHoldTexts(holdLine);
        this.pickups = pickups;
    }

    /**
     * The slot wiring over {@code bound}, {@code git} and {@code heartbeat}.
     *
     * <p><b>Metz test.</b> The two commands call this with substituted collaborators, never with
     * a flag. The moment a boolean, a mode or an {@code if (serve)} appears in here, the
     * abstraction is wrong: split it into a take and a serve construction, or inline it back into
     * both callers.
     */
    SlotWiring slotWiring(BoundTracker bound, TaskGit git, TakeHeartbeat heartbeat) {
        return wiring(bound, git, heartbeat.progress(), heartbeat, ConditionWiring::refusing);
    }

    /**
     * The slot wiring of an explicit {@code take <ref>}, one ref or a batch: as {@link
     * #slotWiring(BoundTracker, TaskGit, TakeHeartbeat)}, with a round port that admits every round —
     * naming the task is the operator's statement that the hold is over (design D8 of
     * add-subscription-limit-gate).
     */
    SlotWiring explicitSlotWiring(BoundTracker bound, TaskGit git, TakeHeartbeat heartbeat) {
        return wiring(bound, git, heartbeat.progress(), heartbeat, ConditionWiring::admittingAll);
    }

    /**
     * The slot wiring of a command that keeps a ledger ({@code serve}): as {@link #slotWiring(BoundTracker,
     * TaskGit, TakeHeartbeat)}, with every slot's engine also fanning into {@code roundLedger}, the
     * {@code roundOutcome} write point (NFR-O2, UX3 of define-executor-contract).
     */
    SlotWiring slotWiring(BoundTracker bound, TaskGit git, TakeHeartbeat heartbeat, EngineEventListener roundLedger) {
        return wiring(
                bound,
                git,
                new CompositeEngineEventListener(List.of(heartbeat.progress(), roundLedger)),
                heartbeat,
                ConditionWiring::refusing);
    }

    /** The one construction; {@code binding} is the command's round gate (design D7, D8, D18). */
    private SlotWiring wiring(
            BoundTracker bound,
            TaskGit git,
            EngineEventListener slotListener,
            TakeHeartbeat heartbeat,
            ConditionBinding binding) {
        RunAssembly listened = assembly.withExtraListener(
                        new CompositeEngineEventListener(List.of(pickups, slotListener)))
                .withPipelineSource(pipelineSource);
        RunAssembly slotAssembly = listened.withConditionWiring(binding.over(
                bound.tracker(), bound.accounts(), listened.timeEquipment().clock()));
        return new SlotWiring(
                slotAssembly,
                git,
                resolvedClone.getObject(),
                taskIdMdcKey,
                new AbortFuse(
                        new AbortHandler(
                                bound.tracker(), slotAssembly.timeEquipment().clock()),
                        bound.trackerConfig().abortThreshold()),
                bound.credentialEnvVars(),
                // FR14, D17 of harden-verification-integrity: a box creation that finds too little
                // free space first reclaims this command's own unowned leftovers, judged as its sweep
                // judges them — the tenure book, the stamps and the bound tracker's listing.
                containerTakeSupport.reclaimingThrough(
                        new BoxOwnership(git.epochs(), bound.tracker()::listOpen, bound::instanceId)),
                heartbeat.tenure(),
                bound.trustedBase(),
                providerHolds(bound, slotAssembly),
                pickups);
    }

    /** A command's binding of the round gate: one of {@link ConditionWiring}'s two tracker bindings. */
    @FunctionalInterface
    private interface ConditionBinding {
        ConditionWiring over(ConditionTracker tracker, ProviderAccounts accounts, InstantSource clock);
    }

    /**
     * The slot's recorder of a provider hold (design D10 of add-subscription-limit-gate): over the
     * bound tracker the slot claims through, so the condition, the held marker and the release reach
     * one tracker; the factory's accounts and the executors the startup law declares; and the clock
     * of the slot's own assembly, which stamps the record and judges the strike rule.
     */
    private ProviderHoldRecorder providerHolds(BoundTracker bound, RunAssembly slotAssembly) {
        ProviderConditions conditions = new ProviderConditions(
                bound.tracker(),
                bound.accounts(),
                DeclaredExecutors.of(bound.definition()),
                slotAssembly.timeEquipment().clock());
        return new ProviderHoldRecorder(conditions, bound.instanceId(), holdTexts);
    }
}
