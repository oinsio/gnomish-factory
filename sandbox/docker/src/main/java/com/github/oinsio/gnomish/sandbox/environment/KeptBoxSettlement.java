package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.DenialIdentity;
import com.github.oinsio.gnomish.domain.engine.Finding;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What a resume does with the round boxes an earlier tenure of its task left (design D20 of
 * harden-verification-integrity; ADR 0021, "Kept → Disposed: salvaged at resume"): for every box the
 * present tenure did not create, found by stamp — a container still running is stopped first, the
 * guard is read once from its beginning, the work is salvaged through a helper over the volume
 * (or not, over an interrupted verification), and the box is disposed.
 *
 * <p>The guard read keeps the denial record honest across the takeover. The kept guard is read from
 * its beginning, with no position (design D10 of fix-egress-denial-channel), through the one reader
 * of a guard ({@link KeptBox#guardDenials}, design D13), so its loss is counted like a live read's;
 * the denials the task already records — at its tip and in its history's round records — are
 * dropped by their identities ({@link
 * RecordedDenialMerge}), and what is left — the denials no recorded round reports and any loss
 * marker — is handed to the caller, never into the next round's record (FR12).
 *
 * <p>No operation disposes a box unread, and none disposes one whose guard still holds what no
 * record reports (design D16 of fix-egress-denial-channel): each returns {@link KeptGuardDenials},
 * the denials and the handle that disposes the boxes holding them, so its caller records the
 * denials before the boxes go. With {@link KeptGuardDenials}, this is the only place a {@link
 * KeptBox} is disposed ({@code GuardLogReadOwnerSpec}).
 *
 * <p>Implements FR9, NFR-R4, NFR-R3 of harden-verification-integrity; FR7, FR12, FR16, FR17 of
 * fix-egress-denial-channel.
 */
final class KeptBoxSettlement {

    private static final Logger log = LoggerFactory.getLogger(KeptBoxSettlement.class);

    private final BoxEquipment equipment;
    private final RunOwnership ownership;
    private final String baseKey;
    private final BoxGitLink link;
    private final Supplier<Set<DenialIdentity>> recorded;
    private final KeptBoxes boxes;

    KeptBoxSettlement(
            BoxEquipment equipment,
            RunOwnership ownership,
            String baseKey,
            BoxGitLink link,
            Supplier<Set<DenialIdentity>> recorded) {
        this.equipment = equipment;
        this.ownership = ownership;
        this.baseKey = baseKey;
        this.link = link;
        this.recorded = recorded;
        this.boxes = new KeptBoxes(equipment.docker());
    }

    /**
     * Stops every box of the key in the project, whoever created it: the run's keep at its end
     * ({@link ContainerEnvironments#stopKeeping}), which a box an earlier, dead run left running
     * reaches too.
     */
    void stopAll() {
        boxes.find(ownership.boxesOf(baseKey)).forEach(KeptBox::stop);
    }

    /**
     * Settles every box of the key in the project, whoever created it ({@code --discard-work}),
     * salvaging nothing (design D16 of fix-egress-denial-channel).
     *
     * @return the denials of the guards no record reports and the handle that disposes their boxes
     */
    KeptGuardDenials disposeAll() {
        return settle(boxes.find(ownership.boxesOf(baseKey)), box -> true);
    }

    /**
     * Stops, reads and salvages through a helper every box an earlier tenure left; a box whose
     * salvage settled and whose guard holds nothing to record is disposed at once.
     *
     * @return the denials of the guards no record reports and the handle that disposes their boxes
     */
    KeptGuardDenials salvage(String branch, KeptWorkSalvage work) {
        SalvageHelpers helpers = new SalvageHelpers(equipment, ownership, link, branch);
        return settle(boxes.find(ownership.boxesBefore(baseKey)), box -> box.salvage(helpers, work));
    }

    /**
     * Stops and reads every box an earlier tenure left, salvaging nothing.
     *
     * @return the denials of the guards no record reports and the handle that disposes their boxes
     */
    KeptGuardDenials release() {
        return settle(boxes.find(ownership.boxesBefore(baseKey)), box -> true);
    }

    /**
     * Stop, read, the operation's own step, then the decision of design D16: a box whose step
     * settled and whose guard holds nothing to record goes at once, guard included; one whose guard
     * holds a denial no record reports is held for the returned handle; one whose step did not
     * settle stays kept. The denials of every box read are handed back, held or not.
     *
     * <p>The recorded identities are read only when a box was found (design D20 of
     * model-task-run-aggregate): their read walks the task's history, and a settlement that finds
     * no box has no guard to merge.
     */
    private KeptGuardDenials settle(List<KeptBox> found, Predicate<KeptBox> step) {
        if (found.isEmpty()) {
            return new KeptGuardDenials(List.of(), List.of());
        }
        Set<DenialIdentity> identities = recorded.get();
        List<Denial> denials = new ArrayList<>();
        List<KeptBox> held = new ArrayList<>();
        for (KeptBox box : found) {
            box.stop();
            List<Denial> surplus = readGuard(box, identities);
            denials.addAll(surplus);
            if (!step.test(box)) {
                continue;
            }
            if (surplus.isEmpty()) {
                box.dispose();
            } else {
                held.add(box);
            }
        }
        return new KeptGuardDenials(denials, held);
    }

    private List<Denial> readGuard(KeptBox box, Set<DenialIdentity> identities) {
        Optional<List<Denial>> read = box.guardDenials();
        if (read.isEmpty()) {
            return List.of();
        }
        RecordedDenialMerge merge = new RecordedDenialMerge(baseKey);
        merge.restore(identities);
        List<Denial> surplus = merge.merge(read.get());
        if (!surplus.isEmpty()) {
            // The caller records these or writes the coded line that says where they went
            // (design D16): this line is only the per-box detail of what the merge left.
            log.debug(
                    "the guard of the kept box {} holds {} finding(s) the tip does not record; handed to"
                            + " the settlement's caller: {}",
                    FactoryDockerLabels.containerName(box.name()),
                    surplus.size(),
                    Denial.findings(surplus).stream().map(Finding::message).toList());
        }
        return surplus;
    }
}
