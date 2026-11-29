package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.Finding;
import com.github.oinsio.gnomish.sandbox.DenialCursor;
import com.github.oinsio.gnomish.sandbox.DenialRestoration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What a resume does with the round boxes an earlier tenure of its task left (design D20 of
 * harden-verification-integrity; ADR 0021, "Kept → Disposed: salvaged at resume"): for every box the
 * present tenure did not create, found by stamp — a container still running is stopped first, the
 * guard is read once from the recorded cursor, the work is salvaged through a helper over the volume
 * (or not, over an interrupted verification), and the box is disposed.
 *
 * <p>The guard read keeps the denial record honest across the takeover. What the kept guard logged
 * past the recorded cursor belongs to no round the factory recorded: it goes to the log with the
 * salvage, never into the next round's record. A guard read here is no lost source, so the offer the
 * next round box gets ({@link #offer}) drops a position naming it, and that box reads its own guard
 * from the beginning with no loss marker; a guard that could not be read keeps the position, so the
 * loss is still reported in-band (FR8 of fix-denial-attribution-durability).
 *
 * <p>Implements FR9, NFR-R4, NFR-R3 of harden-verification-integrity.
 */
final class KeptBoxSettlement {

    private static final Logger log = LoggerFactory.getLogger(KeptBoxSettlement.class);

    private final BoxEquipment equipment;
    private final RunOwnership ownership;
    private final String baseKey;
    private final BoxGitLink link;
    private final Supplier<DenialRestoration> restoration;

    /**
     * The guard sources this run read from the recorded cursor. Written by the resume's thread before
     * any round box is built and read at each build ({@link #offer}); a concurrent set, so a build on
     * another thread sees every write without a lock.
     */
    private final Set<String> readSources = ConcurrentHashMap.newKeySet();

    KeptBoxSettlement(
            BoxEquipment equipment,
            RunOwnership ownership,
            String baseKey,
            BoxGitLink link,
            Supplier<DenialRestoration> restoration) {
        this.equipment = equipment;
        this.ownership = ownership;
        this.baseKey = baseKey;
        this.link = link;
        this.restoration = restoration;
    }

    /**
     * Stops every box of the key in the project, whoever created it: the run's keep at its end
     * ({@link ContainerEnvironments#stopKeeping}), which a box an earlier, dead run left running
     * reaches too.
     */
    void stopAll() {
        KeptBox.find(equipment.docker(), ownership.boxesOf(baseKey)).forEach(box -> {
            box.stop();
            release(box);
        });
    }

    /** Disposes every box of the key in the project, whoever created it ({@code --discard-work}). */
    void disposeAll() {
        KeptBox.find(equipment.docker(), ownership.boxesOf(baseKey)).forEach(box -> {
            box.dispose();
            release(box);
        });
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
        DenialRestoration recorded = restoration.get();
        for (KeptBox box : KeptBox.find(equipment.docker(), ownership.boxesBefore(baseKey))) {
            try {
                box.stop();
                readGuard(box, recorded);
                last.accept(box);
            } finally {
                // Disposed, or kept as it was when the salvage threw: either way no longer in use.
                release(box);
            }
        }
    }

    /**
     * The box leaves the process's live set once it is kept or disposed (NFR-R3, design D10, D18):
     * a kept round box is judged by the sweep from its stamp and its task's state from now on. A
     * stop the runtime refused leaves a running box in no live set, which the sweep stops.
     */
    private void release(KeptBox box) {
        equipment.liveBoxes().releaseBox(box.name());
    }

    private void readGuard(KeptBox box, DenialRestoration recorded) {
        String source = box.guardSource();
        String since = recorded.position()
                .filter(cursor -> cursor.source().equals(source))
                .map(DenialCursor::position)
                .orElse(null);
        Optional<List<Denial>> read = box.guardDenials(since, source);
        if (read.isEmpty()) {
            return;
        }
        if (source != null) {
            readSources.add(source);
        }
        RecordedDenialMerge merge = new RecordedDenialMerge(baseKey);
        merge.restore(recorded.recorded());
        List<Denial> surplus = merge.merge(read.get());
        if (!surplus.isEmpty()) {
            log.info(
                    "the guard of the kept box {} logged {} denial(s) past the recorded cursor, which no recorded"
                            + " round reports; logged with the salvage, recorded in no round: {}",
                    FactoryDockerLabels.containerName(box.name()),
                    surplus.size(),
                    Denial.findings(surplus).stream().map(Finding::message).toList());
        }
    }

    /**
     * The offer a round box built after the settlement gets: {@code recorded} as it is, or without
     * its position when that position names a guard this settlement read.
     */
    DenialRestoration offer(DenialRestoration recorded) {
        boolean read = recorded.position()
                .map(DenialCursor::source)
                .filter(readSources::contains)
                .isPresent();
        return read ? new DenialRestoration(Optional.empty(), recorded.recorded()) : recorded;
    }
}
