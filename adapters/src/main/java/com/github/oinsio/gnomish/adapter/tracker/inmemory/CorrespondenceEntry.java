package com.github.oinsio.gnomish.adapter.tracker.inmemory;

import com.github.oinsio.gnomish.DoNotMutate;
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity;
import org.jspecify.annotations.Nullable;

/**
 * One line of a task's tracker-thread history (UX4 of add-tracker-port: "The tracker issue thread
 * alone tells the story of a task: claim, reports, decisions, acks, aborts, final summary —
 * readable without access to factory logs"). {@link InMemoryTracker} appends one entry per
 * coordination write ({@code claim}, {@code park}, {@code finish}, {@code recordAbort}, {@code
 * acknowledgeDecision}, {@code postNote}, {@code recordProgress}, {@code heartbeat}, and stale-claim
 * removal) so a test — or a future
 * operator-facing rendering — can read the whole story back in order, exactly as a human would
 * scroll a real tracker's comment feed. {@code release} carries no fact worth narrating (design
 * D2: it deliberately leaves the logical state untouched) and appends nothing.
 *
 * <p>Deliberately NOT part of the {@link com.github.oinsio.gnomish.app.port.tracker.Tracker} port
 * (FR1 keeps the port at exactly its fourteen operations — ten from add-tracker-port,
 * {@code recordProgress} from design D1 of fix-abort-progress-reset, and the lease-maintenance
 * trio {@code listOpen}/{@code heartbeat}/{@code removeStaleClaim} from add-claim-heartbeat):
 * this is an in-memory-adapter-only implementation detail, exposed
 * read-only via {@link InMemoryTrackerHarness#thread}.
 *
 * <p>A {@link Kind#HELD} entry is the held marker {@code markHeld} writes: its text is the caller's
 * note and {@code held} names the condition that holds the task, the one fact the ready listing
 * derives from it (FR9 of add-subscription-limit-gate). No other kind carries a condition.
 *
 * <p>Inert value data compared by content.
 *
 * <p>Implements FR1, FR3, FR18, M3, UX4 of add-tracker-port; FR9, FR16 of add-subscription-limit-gate.
 *
 * @param kind which coordination write produced this entry
 * @param text a short, human-readable one-line narration of the fact recorded; never blank
 * @param held the condition a {@link Kind#HELD} entry names; null for every other kind
 */
public record CorrespondenceEntry(
        Kind kind, String text, @Nullable ConditionIdentity held) {

    public CorrespondenceEntry {
        requireValid(kind, text, held);
    }

    public CorrespondenceEntry(Kind kind, String text) {
        this(kind, text, null);
    }

    /** The held marker: {@code note} as its text, naming {@code condition} (FR9 of add-subscription-limit-gate). */
    static CorrespondenceEntry held(ConditionIdentity condition, String note) {
        return new CorrespondenceEntry(Kind.HELD, note, condition);
    }

    /**
     * Fails fast on a blank text, and on a condition carried by any kind but {@link Kind#HELD} or
     * missing from one. Kept as an explicit static method rather than inline in the compact
     * constructor: PIT's record filter suppresses all mutations inside a record's canonical
     * constructor, which would silently exempt this validation from the 100% mutation gate.
     *
     * <p>PIT documented exception (testing.md, "JVMTI redefinition limit"): {@code @DoNotMutate}
     * because hot-swapping a mutant of this record into a loaded minion fails with "class
     * redefinition failed: attempted to change the class NestHost, NestMembers, Record, or
     * PermittedSubclasses attribute" (hcoles/pitest#1285) — measured on the blank check and on one
     * of the two kind/condition negations (RUN_ERROR, 2026-12-09), while the sibling negation was
     * killed. Every branch stays covered: {@code InMemoryHeldFactSpec}'s table of the four invalid
     * shapes, and every valid entry the in-memory specs write.
     */
    @DoNotMutate
    private static void requireValid(Kind kind, String text, @Nullable ConditionIdentity held) {
        if (text.isBlank()) {
            throw new IllegalArgumentException("CorrespondenceEntry.text must not be blank");
        }
        if ((kind == Kind.HELD) != (held != null)) {
            throw new IllegalArgumentException("CorrespondenceEntry names a condition exactly when its kind is HELD");
        }
    }

    /** Which port write produced a {@link CorrespondenceEntry}, mirroring the tracker thread's own vocabulary. */
    public enum Kind {
        CLAIM,
        PARK,
        FINISH,
        ABORT,
        ACK,
        NOTE,
        PROGRESS,
        HEARTBEAT,
        STALE_CLAIM_REMOVED,
        INDEX_REPAIR,
        /** The held marker of {@code markHeld}: a note, never a transition (FR9 of add-subscription-limit-gate). */
        HELD
    }
}
