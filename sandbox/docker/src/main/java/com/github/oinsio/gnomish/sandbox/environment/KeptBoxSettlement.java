package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.DenialIdentity;
import com.github.oinsio.gnomish.domain.engine.Finding;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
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
 * the denials the branch tip already records are dropped by their identities ({@link
 * RecordedDenialMerge}), and what is left — the denials no recorded round reports and any loss
 * marker — goes to the log with the salvage, never into the next round's record (FR12).
 *
 * <p>Implements FR9, NFR-R4, NFR-R3 of harden-verification-integrity; FR7, FR12 of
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

    /** Disposes every box of the key in the project, whoever created it ({@code --discard-work}). */
    void disposeAll() {
        boxes.find(ownership.boxesOf(baseKey)).forEach(KeptBox::dispose);
    }

    /** Stops, reads, salvages through a helper and disposes every box an earlier tenure left. */
    void salvage(String branch, KeptWorkSalvage work) {
        SalvageHelpers helpers = new SalvageHelpers(equipment, ownership, link, branch);
        settle(box -> box.salvage(helpers, work));
    }

    /** Stops, reads and disposes every box an earlier tenure left, salvaging nothing. */
    void release() {
        settle(KeptBox::dispose);
    }

    private void settle(Consumer<KeptBox> last) {
        Set<DenialIdentity> identities = recorded.get();
        for (KeptBox box : boxes.find(ownership.boxesBefore(baseKey))) {
            box.stop();
            readGuard(box, identities);
            last.accept(box);
        }
    }

    private void readGuard(KeptBox box, Set<DenialIdentity> identities) {
        Optional<List<Denial>> read = box.guardDenials();
        if (read.isEmpty()) {
            return;
        }
        RecordedDenialMerge merge = new RecordedDenialMerge(baseKey);
        merge.restore(identities);
        List<Denial> surplus = merge.merge(read.get());
        if (!surplus.isEmpty()) {
            log.info(
                    "the guard of the kept box {} holds {} finding(s) no recorded round reports; logged with"
                            + " the salvage, recorded in no round: {}",
                    FactoryDockerLabels.containerName(box.name()),
                    surplus.size(),
                    Denial.findings(surplus).stream().map(Finding::message).toList());
        }
    }
}
