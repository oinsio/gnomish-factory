package com.github.oinsio.gnomish.domain.branch;

import com.github.oinsio.gnomish.domain.engine.RunState;

/**
 * The classification of a task branch tip: its file set and envelope versions mapped to exactly one
 * name from a closed set: six reasons a copy of a branch cannot be read as a task run, {@link
 * Delivered}, and {@link Run}, a readable run in one of the seven run states (design D19 of
 * model-task-run-aggregate). Sealed, so every reader switches without a default branch and
 * adding a shape fails the build until each reader names it (FR2).
 *
 * <p>The shapes and their meanings are owned by the {@code task-branch-contract} capability, in its
 * "Total branch-shape classification" requirement — this type realizes that table and does not
 * restate it. The recovery owner and disposition per shape ({@code docs/adr/0003-crash-consistency.md})
 * are realized by {@link #recoveryOwner()} / {@link #disposition()}, in one place.
 *
 * <p>Implements FR1, FR2, FR15 of harden-task-branch-contract; FR1, FR2 of fix-claim-epoch-fence;
 * FR11 of make-checkpoint-gate-durable; FR10 of fix-terminal-receipt-convergence; FR23 of
 * harden-verification-integrity; FR15, FR16, G8 of model-task-run-aggregate.
 */
public sealed interface BranchShape {

    /** The branch ref exists but carries no STARTED commit. */
    record Bare() implements BranchShape {}

    /**
     * A readable task run, standing in one {@link RunState} (design D19 of model-task-run-aggregate).
     * The run state is the run's own, answered by {@code TaskRun.runState()}: this type declares no
     * name of its own for one, and every query below is answered for a run by its state.
     *
     * <p>Implements FR15, FR16, G8 of model-task-run-aggregate.
     *
     * @param state where the run stands; never null
     */
    record Run(RunState state) implements BranchShape {}

    /** Cleanup completed — found in history, so commits made after cleanup do not hide it. */
    record Delivered() implements BranchShape {}

    /**
     * An envelope declares a version this factory does not support — its own shape, never a flavour
     * of {@link Corrupt}, so the diagnosis names the version instead of a parse failure.
     *
     * @param fileName the envelope that declared it, e.g. {@code "state.json"}
     * @param observedVersion the version found on the wire, or {@code -1} when the field was absent
     * @param supportedVersion the version this factory supports
     */
    record UnsupportedVersion(String fileName, int observedVersion, int supportedVersion) implements BranchShape {}

    /**
     * The tip carries a factory envelope and the clone holds no register for the task — as an
     * operator's or an IDE's {@code git fetch}, or a {@code git clone}, leaves a task branch. A state
     * of the clone, not of the branch: nothing is read at a register that is not there, and the
     * touchpoint fetch, which lands the register beside the branch, is what converges it (design D13
     * of fix-terminal-receipt-convergence). Never {@link Unknown}, which is a present and diverged
     * pair, and never {@link Bare}, which carries no envelope.
     *
     * <p>Implements FR10 of fix-terminal-receipt-convergence.
     *
     * @param register the register's ref name, which resolved to nothing in this clone
     * @param tip the branch tip's id
     */
    record Unregistered(String register, String tip) implements BranchShape {}

    /**
     * The tip stands above a registered commit whose run is {@link RunState.Parked}, {@link
     * RunState.Aborted} or {@link RunState.AwaitingApproval}: no factory writer moves the branch
     * without its register while such a run stands, so the range is someone else's by the factory's own record. Its one recovery owner is
     * the operator's admission (design D27, D28 of harden-verification-integrity).
     *
     * <p>Implements FR23 of harden-verification-integrity.
     *
     * @param register the registered commit's id
     * @param tip the branch tip's id
     */
    record ForeignRange(String register, String tip) implements BranchShape {}

    /**
     * Content is unreadable or self-contradictory.
     *
     * @param reason names the offending file and the observed versus expected content
     */
    record Corrupt(String reason) implements BranchShape {}

    /**
     * A legal-but-unrecognized combination — the shape that keeps the classification total.
     *
     * @param reason what combination was observed, for the quarantine diagnosis
     */
    record Unknown(String reason) implements BranchShape {}

    /**
     * The one component responsible for converging this shape to a clean state.
     * @return this shape's recovery owner; never null
     */
    default RecoveryOwner recoveryOwner() {
        return switch (this) {
            case Bare() -> RecoveryOwner.TAKE_ROUTING;
            case Run(RunState state) -> ownerOf(state);
            case Delivered() -> RecoveryOwner.NONE;
            case Unregistered _ -> RecoveryOwner.TOUCHPOINT_FETCH;
            case ForeignRange _ -> RecoveryOwner.OPERATOR_ADMISSION;
            case UnsupportedVersion _, Corrupt _, Unknown _ -> RecoveryOwner.RECOVERY_BUDGET;
        };
    }

    /**
     * What this shape's owner does with the frozen state: complete it, discard it, quarantine it,
     * or nothing.
     * @return this shape's recovery disposition; never null
     */
    default RecoveryDisposition disposition() {
        return switch (this) {
            // Every run state rolls forward, Aborted as Parked does (design D19).
            case Bare(), Run _ -> RecoveryDisposition.ROLL_FORWARD;
            case Delivered() -> RecoveryDisposition.TERMINAL;
            // What a reader does after its own read: a branch still Unregistered then has no
            // register to roll forward from (design D13 of fix-terminal-receipt-convergence).
            case Unregistered _, ForeignRange _, UnsupportedVersion _, Corrupt _, Unknown _ ->
                RecoveryDisposition.QUARANTINE;
        };
    }

    /**
     * Whether the tip of a branch of this shape carries the {@code .gnomish-task/} envelopes an
     * inspector can render a report from (FR16). The four quarantine shapes that name a fault carry
     * nothing trustworthy (an {@link Unregistered} tip has no register to read the envelope at), a
     * {@link Bare} branch carries nothing, and a {@link Delivered} branch had its factory files
     * stripped by the cleanup — for those six, inspection reports the shape itself. A {@link
     * ForeignRange} is read at its registered commit, the factory's own and readable envelope. One
     * owner for the question: the branch reader and the branch lister both ask it.
     *
     * @return {@code true} when a tip of this shape is readable into a status report
     */
    default boolean tipCarriesState() {
        return switch (this) {
            case Run _, ForeignRange _ -> true;
            case Bare(), Delivered() -> false;
            case Unregistered _, UnsupportedVersion _, Corrupt _, Unknown _ -> false;
        };
    }

    /**
     * Whether the {@code serve} janitor's branch pass hands a branch of this shape to the claimless
     * owner (design D5, D13 of fix-terminal-receipt-convergence): a run {@link
     * RunState.CompletedUncleaned}, whose
     * cleanup is owed, and {@link Unregistered}, which only the owner's touchpoint fetch can
     * classify. Every other shape's owner is a claimed run or the operator, or nothing is left.
     *
     * @return {@code true} when the branch pass forwards a branch of this shape
     */
    default boolean forwardedByBranchPass() {
        return switch (this) {
            case Run(RunState state) -> state instanceof RunState.CompletedUncleaned;
            case Unregistered _ -> true;
            case Bare(), Delivered() -> false;
            case ForeignRange _, UnsupportedVersion _, Corrupt _, Unknown _ -> false;
        };
    }

    /**
     * This shape's name as a diagnosis, a log line or a table cell shows it: the record's own
     * simple name, and for a readable run its run state's name, so the closed sets name themselves
     * exactly once and a reader of the list of {@code gnomish status} meets the words it knows
     * (FR16, NFR-O1, UX4; design D19 of model-task-run-aggregate).
     * @return the shape's name, e.g. {@code "Delivered"}; never blank
     */
    default String label() {
        return this instanceof Run(RunState state) ? state.label() : getClass().getSimpleName();
    }

    /** The recovery owner of a readable run, by its state: {@code Aborted} has {@code Parked}'s (D19). */
    private static RecoveryOwner ownerOf(RunState state) {
        return switch (state) {
            case RunState.Created(), RunState.InProgress(), RunState.AwaitingApproval(), RunState.Answered() ->
                RecoveryOwner.STAGE_ENGINE;
            case RunState.Parked(), RunState.Aborted() -> RecoveryOwner.TERMINAL_TRANSITION;
            case RunState.CompletedUncleaned() -> RecoveryOwner.COMPLETION_FINISH;
        };
    }

    /** Whether a readable run in {@code state} is on the healthy progression: a gate is clean. */
    private static boolean cleanRun(RunState state) {
        return switch (state) {
            case RunState.Created(), RunState.InProgress(), RunState.AwaitingApproval(), RunState.Answered() -> true;
            case RunState.Parked(), RunState.Aborted(), RunState.CompletedUncleaned() -> false;
        };
    }

    /**
     * Whether this is the shape a clean pickup expects, needing no repair line (NFR-O1). A gate is
     * clean: it is where every {@code manual} stage stops (FR11 of make-checkpoint-gate-durable).
     *
     * @return {@code true} for the shapes a healthy progression passes through
     */
    default boolean isClean() {
        return switch (this) {
            case Run(RunState state) -> cleanRun(state);
            case Delivered() -> true;
            case Bare() -> false;
            case Unregistered _, ForeignRange _, UnsupportedVersion _, Corrupt _, Unknown _ -> false;
        };
    }
}
