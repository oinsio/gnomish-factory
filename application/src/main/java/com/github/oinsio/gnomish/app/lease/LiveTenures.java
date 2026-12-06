package com.github.oinsio.gnomish.app.lease;

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer;
import com.github.oinsio.gnomish.app.port.git.InvalidTaskIdException;
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * This instance's live tenures at one read of its {@link ClaimEpochBook}: the (task, {@link
 * ClaimEpoch}) pairs the book held when {@link ClaimEpochBook#liveTenures} was called — the read
 * side the sweep asks after it has listed the objects (design D15 as amended 2026-11-30, D18 of
 * harden-verification-integrity; ADR 0021 decision 7).
 *
 * <p>The claim's tenure is the owner's lease: an object this instance stamped is its own for exactly
 * as long as the tenure whose epoch it carries is live, so {@link #holds} is the whole question rows
 * 2 and 8 of ADR 0021's verdict table ask of the book. The task is matched through the task label an
 * object carries, the way the claim-based verdict matched it (design D15): by the base task key — the
 * label with the {@code -j}/{@code -v} suffix of a judge or verification box removed, which the
 * sweep's classification already derives — so the pairs are kept by the key {@link TaskIdSanitizer}
 * derives from the task id. Never by a name, so the unnamed seed helper needs no case of its own, and
 * never by the raw label, which would leave a live tenure's judge and verification boxes unheld. A task id that does not sanitize names no box
 * at all (no object of it can exist), so it is left out of the read rather than failing a pass.
 *
 * <p>Immutable: a snapshot detached from later writes of the book. Every tenure issued before the
 * read began and not ended since is in it, since the book's writes and this read go through one
 * concurrent map.
 *
 * <p>Implements FR12, NFR-R3 of harden-verification-integrity.
 */
public final class LiveTenures {

    private final Set<Tenure> tenures;

    private LiveTenures(Set<Tenure> tenures) {
        this.tenures = Set.copyOf(tenures);
    }

    /** The read of {@code byTaskId}, a copy of the book's own map taken by the book. */
    static LiveTenures of(Map<String, ClaimEpoch> byTaskId) {
        Set<Tenure> tenures = new HashSet<>();
        byTaskId.forEach((taskId, epoch) -> {
            try {
                tenures.add(new Tenure(TaskIdSanitizer.sanitize(taskId), epoch));
            } catch (InvalidTaskIdException namesNoBox) {
                // No box can be named for this task, so no object can carry its key: nothing to hold.
            }
        });
        return new LiveTenures(tenures);
    }

    /**
     * Whether a tenure of this instance on the task {@code taskKey} names is live under {@code epoch}
     * — the object stamped with them is this instance's own (ADR 0021 row 2) or, stamped by this
     * instance and not held, a leftover (row 8).
     *
     * @param taskKey the object's base task key: its task label with a judge or verification box's
     *     role suffix removed; never null
     * @param epoch the epoch label the object carries; never null
     * @return true when the book held exactly that tenure at the read
     */
    public boolean holds(String taskKey, ClaimEpoch epoch) {
        return tenures.contains(new Tenure(taskKey, epoch));
    }

    /** Whether no tenure was live at the read: then no tracked object is this instance's own. */
    public boolean isEmpty() {
        return tenures.isEmpty();
    }

    private record Tenure(String taskKey, ClaimEpoch epoch) {}
}
