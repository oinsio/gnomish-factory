package com.github.oinsio.gnomish.domain.branch;

import com.github.oinsio.gnomish.domain.engine.RunState;
import org.jspecify.annotations.Nullable;

/**
 * The one place a task branch becomes a named shape (design D3): a total mapping of file set ×
 * envelope version — read at the task's registered commit, the tip contributing only its relation
 * to it (design D13 of tighten-spec-contract) — onto the closed set of {@link BranchShape}. Three media reach it through the
 * tip-reader seam, and all three get the same verdict — three access paths must not become three
 * classifiers.
 *
 * <p>Total and non-throwing by construction: unreadable content is a {@link
 * EnvelopeStatus.Unreadable} fact that classifies to {@link BranchShape.Corrupt}, and a combination
 * this contract does not recognize classifies to {@link BranchShape.Unknown} — never a thrown
 * exception and never a closest match (FR1, NFR-R2). Only environment unavailability surfaces as an
 * error, and it does so before the facts are ever assembled.
 *
 * <p>The order the rules are applied in is itself contract:
 *
 * <ol>
 *   <li>the register first — a tip the registered commit is not an ancestor of is {@link
 *       BranchShape.Unknown} with a diagnosis naming the register and the tip, a branch with no
 *       register whose tip carries an envelope is {@link BranchShape.Unregistered} (a state of the
 *       clone, which the touchpoint fetch converges — design D13 of
 *       fix-terminal-receipt-convergence), and a branch with no register and no envelope is {@link
 *       BranchShape.Bare}; a tip at or above the register classifies by the registered commit alone,
 *       so a record the gnome wrote above it changes nothing (FR13, NFR-S2 of tighten-spec-contract);
 *   <li>then delivery — the registered commit is the cleanup commit — a delivered branch is finished, so a stray post-cleanup file never
 *       re-parks a task that is done;
 *   <li>then the envelope diagnoses (version before parse failure, so a version diagnosis can name
 *       the version);
 *   <li>then the run — the registered commit's readable run is {@link BranchShape.Run} in the
 *       state the run itself answers ({@code TaskRun.runState()}, design D19 of
 *       model-task-run-aggregate), so the classifier holds no rule of its own about a gate, an
 *       outcome or a round; a {@code task.json} that records no outcome with no {@code
 *       state.json}, a pre-contract tip, is a run in {@link RunState.Created} and resumes the first
 *       stage from scratch (FR3), and one that records an outcome is {@link BranchShape.Unknown};
 *   <li>last, the tip's place above it — a tip above a registered commit whose run is {@link
 *       RunState.Parked}, {@link RunState.Aborted} or {@link RunState.AwaitingApproval} is {@link
 *       BranchShape.ForeignRange}: no factory writer puts a commit there, so the range is someone
 *       else's by the factory's own pointer and record, never by a commit's author or message
 *       (design D28 of harden-verification-integrity). {@link RunState.Answered} is not such a
 *       state: the first round after an answer runs on the decision commit.
 * </ol>
 *
 * <p>The claim epoch stamped on the tip is not an input: a tip written by an earlier tenure
 * classifies exactly as the same tip unstamped would, so a reclaim routes on content and resumes
 * (fix-claim-epoch-fence FR1, FR2).
 *
 * <p>Implements FR1, FR2, FR3, FR13, FR15, NFR-R2 of harden-task-branch-contract; FR1, FR2 of
 * fix-claim-epoch-fence; FR11 of make-checkpoint-gate-durable; FR13, NFR-S2 of
 * tighten-spec-contract; FR10 of fix-terminal-receipt-convergence; FR23 of
 * harden-verification-integrity; FR3, FR4, FR15, FR16, G8 of model-task-run-aggregate.
 */
public final class BranchShapeClassifier {

    /**
     * The task envelope's path-tail, as a diagnosis names it. An alias of {@link
     * EnvelopePaths#TASK_FILE}, which owns the spelling for every module (design D8 of
     * fix-envelope-medium); kept here for its existing readers.
     */
    public static final String TASK_FILE = EnvelopePaths.TASK_FILE;

    /**
     * The state envelope's path-tail, as a diagnosis names it. An alias of {@link
     * EnvelopePaths#STATE_FILE}, on the same terms as {@link #TASK_FILE}.
     */
    public static final String STATE_FILE = EnvelopePaths.STATE_FILE;

    /**
     * Classifies one branch tip.
     *
     * @param facts everything read from the tip; never null
     * @return exactly one shape; never null, and never a thrown exception for any content
     */
    public BranchShape classify(BranchTipFacts facts) {
        BranchShape unregistered = unregistered(facts.tipRelation());
        if (unregistered != null) {
            return unregistered;
        }
        if (facts.registeredCleanup()) {
            return new BranchShape.Delivered();
        }
        BranchShape envelopeFault = envelopeFault(facts);
        if (envelopeFault != null) {
            return envelopeFault;
        }
        if (facts.taskEnvelope() instanceof EnvelopeStatus.Absent) {
            return facts.stateEnvelope() instanceof EnvelopeStatus.Absent
                    ? new BranchShape.Bare()
                    : new BranchShape.Unknown(STATE_FILE + " present without " + TASK_FILE);
        }
        return foreign(readable(facts), facts.tipRelation());
    }

    /**
     * {@code registered} as the branch's shape, unless the tip stands above a registered commit whose
     * run is parked, aborted or at a gate — then the commits above it are a foreign range (design
     * D28 rule 1 of harden-verification-integrity, stated by the run states in design D19 of
     * model-task-run-aggregate).
     */
    private static BranchShape foreign(BranchShape registered, TipRelation relation) {
        if (registered instanceof BranchShape.Run(RunState state)
                && noFactoryWriterAbove(state)
                && relation instanceof TipRelation.AboveRegister(String register, String tip)) {
            return new BranchShape.ForeignRange(register, tip);
        }
        return registered;
    }

    /**
     * The shape a tip that does not stand at or above its registered commit takes, or null when it
     * does. Nothing is read at such a tip but the presence of an envelope, so no shape is guessed
     * from content the factory never registered.
     */
    private static @Nullable BranchShape unregistered(TipRelation relation) {
        return switch (relation) {
            case TipRelation.AtRegister(), TipRelation.AboveRegister _ -> null;
            case TipRelation.Diverged(String register, String tip) ->
                new BranchShape.Unknown(
                        "the factory register " + register + " is not an ancestor of the branch tip " + tip);
            case TipRelation.NoRegister(String register, String tip, boolean tipCarriesEnvelope) ->
                tipCarriesEnvelope ? new BranchShape.Unregistered(register, tip) : new BranchShape.Bare();
        };
    }

    /**
     * The version and parse diagnoses of both envelopes, task envelope first: identity comes before
     * state, so a tip whose {@code task.json} is the broken one says so.
     */
    private static @Nullable BranchShape envelopeFault(BranchTipFacts facts) {
        BranchShape taskFault = faultOf(TASK_FILE, facts.taskEnvelope());
        return taskFault != null ? taskFault : faultOf(STATE_FILE, facts.stateEnvelope());
    }

    /**
     * The shape one envelope's read status names, or null when the envelope is absent or parsed:
     * the one naming of a file that could not be read, shared by the classification of a tip and by
     * the read of the record behind a delivered tip, so a file is diagnosed in the same words
     * wherever it is met (UX2, design D3 as amended 2026-12-20 of model-task-run-aggregate).
     *
     * @param fileName the envelope's path-tail, {@link #TASK_FILE} or {@link #STATE_FILE}
     * @param status what the read of that envelope found; never null
     * @return {@link BranchShape.UnsupportedVersion} or {@link BranchShape.Corrupt} naming the file,
     *     or null for {@link EnvelopeStatus.Absent} and {@link EnvelopeStatus.Parsed}
     */
    public static @Nullable BranchShape faultOf(String fileName, EnvelopeStatus status) {
        return switch (status) {
            case EnvelopeStatus.Absent(), EnvelopeStatus.Parsed() -> null;
            case EnvelopeStatus.UnsupportedVersion version ->
                new BranchShape.UnsupportedVersion(fileName, version.observedVersion(), version.supportedVersion());
            case EnvelopeStatus.Unreadable unreadable -> new BranchShape.Corrupt(fileName + ": " + unreadable.reason());
        };
    }

    /**
     * The shape of a tip known readable whose {@code task.json} is present: the run's own state; for
     * a tip with no {@code state.json}, a run in {@link RunState.Created} when its {@code task.json}
     * records no outcome (a pre-contract tip, FR3) and {@link BranchShape.Unknown} when it records
     * one, since no writer lands an outcome without a state (design D19 as amended 2026-12-20 of
     * model-task-run-aggregate); and {@link BranchShape.Unknown} for parsed envelopes the reader
     * built no run from, which keeps the classification total.
     */
    private static BranchShape readable(BranchTipFacts facts) {
        if (facts.run().isPresent()) {
            return new BranchShape.Run(facts.run().get().runState());
        }
        if (!(facts.stateEnvelope() instanceof EnvelopeStatus.Absent)) {
            return new BranchShape.Unknown(TASK_FILE + " and " + STATE_FILE + " parsed without a task run");
        }
        return facts.taskRecordsOutcome()
                ? new BranchShape.Unknown(TASK_FILE + " records an outcome without " + STATE_FILE)
                : new BranchShape.Run(new RunState.Created());
    }

    /**
     * Whether a run in {@code state} stands where no factory writer moves the branch without its
     * register: parked, aborted, or at a gate.
     */
    private static boolean noFactoryWriterAbove(RunState state) {
        return switch (state) {
            case RunState.Parked(), RunState.Aborted(), RunState.AwaitingApproval() -> true;
            case RunState.Created(), RunState.InProgress(), RunState.Answered(), RunState.CompletedUncleaned() -> false;
        };
    }
}
