package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.adapter.git.BestEffortClosingPush;
import com.github.oinsio.gnomish.app.port.agent.RoundClose;
import com.github.oinsio.gnomish.app.port.git.InterruptedRoundDenialsWrite;
import com.github.oinsio.gnomish.app.port.git.PendingVerification;
import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.Finding;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import com.github.oinsio.gnomish.sandbox.environment.KeptGuardDenials;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The step every removal of a kept box ends in (design D16 of fix-egress-denial-channel): the one
 * consumer of {@link KeptGuardDenials} and the only place in the composition root that runs its
 * handle. The carrier of the denials the kept guards held is chosen from the task's registered
 * commit, read through the one recogniser ({@link ContainerTipReader#pendingVerification}):
 *
 * <ul>
 *   <li>on a commit that is no interrupted verification the denials commit lands through the
 *       bare-object writer's role, is pushed best-effort, and only then are the boxes disposed; a
 *       write that fails propagates and the boxes stay kept for the pickup that succeeds. A write
 *       that answers {@code false} found a registered commit with no envelope (a delivered task
 *       after its cleanup commit), or one that already holds every entry (a concurrent
 *       settlement's commit landed between the merge's read and this write); the line says both;
 *   <li>on a verifiable interrupted verification released for its resumed round ({@link
 *       #handOver}), the denials are reported and handed back;
 *   <li>on any other interrupted verification (a pending round) they are reported and recorded
 *       nowhere. Either way the boxes go after the line.
 * </ul>
 *
 * <p>An empty list holds no box: the settlement disposed every box whose guard had nothing to
 * record, so the handle has nothing to run and the register is not read.
 *
 * <p>Built once per run by {@link ContainerRunSupport}, whose three operations that reach a kept
 * box ({@code salvageLeftovers}, {@code releaseLeftovers}, {@code disposeExistingEnvironment}) end
 * here.
 *
 * <p>Implements FR16, FR17 of fix-egress-denial-channel.
 */
final class KeptGuardDenialsStep {

    private static final Logger log = LoggerFactory.getLogger(KeptGuardDenialsStep.class);

    private final String taskId;
    private final Path cloneDir;
    // The same bare-object writer the lifecycle store decorates, undecorated, so the step pushes
    // the denials commit itself before it disposes (design D16).
    private final InterruptedRoundDenialsWrite denialsWrite;
    private final BestEffortClosingPush push;
    private final ContainerTipReader reader;

    KeptGuardDenialsStep(
            String taskId,
            Path cloneDir,
            InterruptedRoundDenialsWrite denialsWrite,
            BestEffortClosingPush push,
            ContainerTipReader reader) {
        this.taskId = taskId;
        this.cloneDir = cloneDir;
        this.denialsWrite = denialsWrite;
        this.push = push;
        this.reader = reader;
    }

    /** Settles a salvage's or a disposal's leftovers: nothing is handed to a resumed round. */
    void settle(KeptGuardDenials kept) {
        settle(kept, false);
    }

    /**
     * Settles a release over an interrupted verification, whose caller resumes it.
     *
     * @return the denials the resumed verification takes as its round's own; empty otherwise
     */
    List<Denial> handOver(KeptGuardDenials kept) {
        return settle(kept, true);
    }

    private List<Denial> settle(KeptGuardDenials kept, boolean handsOver) {
        List<Denial> denials = kept.denials();
        if (denials.isEmpty()) {
            return List.of();
        }
        Optional<PendingVerification> registered = reader.pendingVerification();
        if (registered.isEmpty()) {
            if (denialsWrite.append(taskId, denials)) {
                push.pushBestEffort(cloneDir, taskId);
                kept.disposeBoxes();
                return List.of();
            }
            reported(
                    kept,
                    "not recorded by this settlement: the registered commit holds no task envelope,"
                            + " or already holds every one");
            return List.of();
        }
        if (handsOver && registered.get().close() == RoundClose.VERIFIABLE) {
            reported(kept, "handed to the resumed verification of the registered round");
            return denials;
        }
        reported(kept, "recorded nowhere: the registered commit is an interrupted verification no commit may land on");
        return List.of();
    }

    /** The one coded line of a settlement whose denials take no denials commit, then the handle. */
    private void reported(KeptGuardDenials kept, String fate) {
        log.warn(
                OperatorEvent.KEPT_GUARD_DENIALS_UNRECORDED.head()
                        + "the kept guard(s) of task {} held {} egress denial record(s) no record of the task"
                        + " reports, {}; the denied destinations: {}",
                taskId,
                kept.denials().size(),
                fate,
                Denial.findings(kept.denials()).stream().map(Finding::message).toList());
        kept.disposeBoxes();
    }
}
