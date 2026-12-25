package com.github.oinsio.gnomish.app.port.git;

/**
 * The closed set of {@code TaskRepository} lifecycle writes that get a service commit
 * message (design D14): {@link #STARTED} for {@code createTask}, {@link #RESUMED} for the
 * three {@code RunCommand}s applied through {@code TaskRepository#apply} that open a visit with a
 * decision or without one: the return with a reply, the arbiter's decision (each also clears
 * {@code outcome} in the same commit) and the return with no reply (the resumed write, which
 * consumes the outcome without a decision, FR7 of make-checkpoint-gate-durable), so they share the
 * label; {@link #APPROVED} for the approval (the write that opens a {@code manual} gate, FR3 of
 * make-checkpoint-gate-durable), and one variant per {@code TaskOutcome} an {@code End} records
 * — {@link #COMPLETED}, {@link #PAUSED}, {@link
 * #ESCALATED}, {@link #ABORTED} — and {@link #ADMITTED} for the operator's admission, the commit
 * that closes a foreign range on the tip with no tree edit (design D27 of
 * harden-verification-integrity). Three service writes have events of their own (design D6 of
 * fix-untruthful-operator-reports): {@link #CLEANUP} for the cleanup commit of a delivered task,
 * {@link #WRITE_CONFIRMED} for the commit that confirms a terminal tracker write, and {@link
 * #INTERRUPTED_DENIALS} for the commit that appends a kept guard's denials (container medium only).
 *
 * <p>Deliberately closed rather than a free-text event name: {@link #word} switches over every
 * constant exhaustively, so adding another lifecycle write forces a compile error here instead of
 * producing inconsistent wording later. The word lives on the event rather than beside the
 * subject in {@code ServiceCommitMessages} ({@code :adapters:git}) because {@link
 * GitTaskRepositoryException}, a type of this module, prints it too, and this module reaches no
 * adapter: the subject, the anchor line and the failure all take the one word from here (design D6
 * of fix-untruthful-operator-reports).
 *
 * <p>Implements FR2 of add-git-workflow (design D14); FR3, FR7 of make-checkpoint-gate-durable;
 * FR22 of harden-verification-integrity; FR1, FR2 of fix-untruthful-operator-reports.
 */
public enum TaskLifecycleEvent {
    STARTED,
    RESUMED,
    APPROVED,
    COMPLETED,
    PAUSED,
    ESCALATED,
    ABORTED,
    ADMITTED,
    CLEANUP,
    WRITE_CONFIRMED,
    INTERRUPTED_DENIALS;

    /**
     * The event's own word, lower case, as its subject spells it: {@code completed}, {@code cleanup},
     * {@code write-confirmed}, {@code interrupted-denials} (design D6 of fix-untruthful-operator-reports).
     *
     * @return the word the commit subject ends with, the anchor line names and a failure prints
     */
    public String word() {
        return switch (this) {
            case STARTED -> "started";
            case RESUMED -> "resumed";
            case APPROVED -> "approved";
            case COMPLETED -> "completed";
            case PAUSED -> "paused";
            case ESCALATED -> "escalated";
            case ABORTED -> "aborted";
            case ADMITTED -> "admitted";
            case CLEANUP -> "cleanup";
            case WRITE_CONFIRMED -> "write-confirmed";
            case INTERRUPTED_DENIALS -> "interrupted-denials";
        };
    }
}
