package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.DoNotMutate;
import com.github.oinsio.gnomish.domain.pipeline.Signal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The recorded metrics of one executed round within the current stage: its identity — the
 * {@code taskId}, the {@code stage} that ran it and, in a branch mode, the {@code roundToken} it
 * opened on — its {@code round} sequence number, the {@code startedAt} instant the round began, the
 * {@code checkResults} the round produced, and its {@code usage} — one {@link ParticipantUsage}
 * entry per executor invocation of the round (design D14 of define-executor-contract). FR13 records <em>every</em> executed
 * round here — including rounds that ended in {@code CannotVerify} (recorded, not
 * counted against the attempt limit) and {@code DecisionNeeded} rounds (which record no
 * checks).
 *
 * <p>The raw {@link ToolTrace} is deliberately kept OUT (design D5): it lives outside {@code
 * TaskState}, correlated to its round by {@link AttemptKey}.
 *
 * <p>The identity is written by the round's writer and never inferred by a reader (FR14 of
 * define-executor-contract, design D13): the engine stamps {@code taskId}, {@code stage} and
 * {@code round} from the round's {@link AttemptKey} and the {@code roundToken} from the run's
 * {@link com.github.oinsio.gnomish.domain.engine.port.RoundIdentity}, so a round that passed and
 * advanced the position in the same commit still names the stage that ran it. {@code taskId} and
 * {@code stage} are never blank; {@code roundToken} is the tip the round opened on in a branch mode
 * (host git, container) and {@code null} in the in-place run, which has no task branch.
 *
 * <p>{@code round} is the attempt key's number as recorded: non-negative, the round's 0-based
 * position within the current visit of the stage (it restarts on a repeated visit; see {@link
 * AttemptKey}), and the number the round commit's subject renders; its ordering within a visit is
 * the engine's concern and is not enforced here. {@code checkResults} is defensively
 * copied, unmodifiable, and MAY be empty: a {@code DecisionNeeded} round records
 * no checks, and a verdict-less execution records none either. {@code usage} is defensively
 * copied and unmodifiable: the stage's executor as a {@code transform} entry, then each judge vote
 * as a {@code verdict} entry in vote order (FR15 of define-executor-contract); an executor that
 * reported nothing is an {@code ABSENT} entry, never a missing one. Inert value data compared by
 * content.
 *
 * <p>The engine sets an explicit {@code result} (FR13, design D5): an empty {@code checkResults}
 * is ambiguous on its own, so consumers read {@code result} directly.
 *
 * <p>{@code startedAt} is the engine's {@link java.time.InstantSource}
 * reading taken when the round began — the same instant conceptually as the round's {@link
 * EngineEvent.AttemptStarted}, captured at the top of the attempt and threaded through, NOT a
 * fresh reading taken when the round is recorded or persisted (FR15, design D11). Carrying it on
 * the record (engine state) rather than only on the live event is what lets {@code
 * attempts[].startedAt} survive into the git-workflow state file and stay byte-equivalent across
 * an attempt boundary. Required non-null.
 *
 * <p>{@code denials} is the round's egress denials — what the execution environment's guard
 * blocked while the gnome worked — and is deliberately kept OUT of every verdict path (FR2 of
 * fix-denial-report-attachment): a denial is observability, not a gate, so it never feeds the
 * round's {@code result}, the stage's overall verdict, or the prior-failure feedback a retry
 * carries. That is exactly why it is a slot of its own rather than another {@code checkResults}
 * entry: a passing attempt has nowhere else to put one. Defensively copied, unmodifiable, and
 * usually empty.
 *
 * <p>{@code stop} is the escalation content the round raised, carried on the record so it is
 * durable in the same round commit as the result (design D3 of make-checkpoint-gate-durable): a
 * {@link Stop.DecisionNeeded} only on a {@code DECISION_NEEDED} round, a {@link Stop.CannotVerify}
 * only on a {@code CANNOT_VERIFY} round, a {@link Stop.BudgetExhausted} only on a {@code
 * BUDGET_EXHAUSTED} round, refused on any other result. {@link Stop.None} is valid
 * for every result — a pass and a quality failure raise no stop, and a record read from a tip
 * that predates the stop carries none (the wire field absent reads as {@code none}, FR10).
 * Required non-null.
 *
 * <p>{@code signal} is the signal the round gave (design D5, D7 of add-signal-transitions), carried on
 * the record so it is durable in the round's own commit: what the pass transition of {@link
 * TaskState} follows, and what a pickup reads for a transition a limit refused. Only a {@code
 * PASSED} round carries one, since the signal of any other round is ignored (row 16).
 *
 * <p>The component checks live in {@link AttemptRecordChecks}, outside the record: PIT's record
 * filter suppresses every mutation inside a canonical constructor, and since the identity component
 * (task 5.1 of define-executor-contract) its Gregor engine crashes its minion on mutations of the
 * record's own static methods (hcoles/pitest#1285, the JVMTI Record-attribute restriction), so a
 * check kept in the record would leave the 100% gate.
 *
 * <p>Implements FR13 of add-stage-engine; FR15 of add-manual-run; FR2 of
 * fix-denial-report-attachment; FR5 of make-checkpoint-gate-durable; FR7 of
 * define-executor-contract; FR14, FR21 of define-executor-contract (the identity); FR15 of
 * define-executor-contract (the participant list); FR2, FR4 of model-task-run-aggregate (the visit); FR5,
 * FR6 of add-signal-transitions (the signal).
 *
 * @param taskId the task the round belongs to; never blank
 * @param stage the stage that ran the round; never blank
 * @param roundToken the tip the round opened on, in a branch mode; {@code null} in the in-place run
 * @param round the attempt key's number: the round's 0-based sequence number within the current
 *     stage visit; never negative
 * @param result the engine's explicit classification of how the round ended; never
 *     null (FR13, design D5)
 * @param startedAt the Clock reading taken when the round began; never null (FR15, design D11)
 * @param checkResults the verify results produced this round; defensively copied,
 *     unmodifiable, possibly empty
 * @param usage the round's participant entries, one per executor invocation; defensively copied,
 *     unmodifiable (FR15 of define-executor-contract)
 * @param denials the egress denials the round's environment recorded; defensively copied,
 *     unmodifiable, possibly empty; never an input to any verdict
 * @param stop the stop the round raised; never null, {@link Stop.None} when it raised none, and
 *     otherwise of the kind its {@code result} names (FR5 of make-checkpoint-gate-durable)
 * @param visit the number of the {@link StageVisit} the round ran in, stamped by {@link TaskState}
 *     when it records the round; 0 for a round no visit was stamped on yet (design D2 of
 *     model-task-run-aggregate); never negative
 * @param signal the signal the round gave, which the law lets its stage give; empty when it gave
 *     none and on every round that did not pass
 */
public record AttemptRecord(
        String taskId,
        String stage,
        @Nullable RoundToken roundToken,
        int round,
        Result result,
        Instant startedAt,
        List<CheckResult> checkResults,
        List<ParticipantUsage> usage,
        List<Denial> denials,
        Stop stop,
        int visit,
        Optional<Signal> signal) {

    /**
     * How a recorded round ended, set explicitly by the engine when it records the
     * round (FR13, design D5): {@link #PASSED} — verification passed; {@link
     * #QUALITY_FAILURE} — an explicit non-pass verdict (burns an attempt); {@link
     * #CANNOT_VERIFY} — a verdict could not be reached (recorded, not counted); {@link
     * #DECISION_NEEDED} — the executor asked a human before any check ran; {@link
     * #BUDGET_EXHAUSTED} — the executor reported {@code failed/limit}, a bound of the stage was
     * reached (recorded with its usage, not counted; FR7 of define-executor-contract). Carried on the
     * record so consumers read the classification directly rather than inferring it from
     * an (ambiguous) empty check list.
     *
     * <p>Each constant owns its word, the token the state file, the status document, the usage
     * report and the attempt line spell it with ({@link #wire()}), and {@link #fromWire(String)}
     * is its one reader (design D15 of fix-untruthful-operator-reports). The state file is a
     * persisted format, so the words are never renamed.
     */
    public enum Result {
        PASSED("passed"),
        QUALITY_FAILURE("qualityFailure"),
        CANNOT_VERIFY("cannotVerify"),
        DECISION_NEEDED("decisionNeeded"),
        BUDGET_EXHAUSTED("budgetExhausted");

        private final String wire;

        Result(String wire) {
            this.wire = wire;
        }

        /** The lowerCamel word every document and the attempt line spell this result with. */
        public String wire() {
            return wire;
        }

        /**
         * The result {@code token} names, compared exactly (no case folding).
         *
         * @param token a document's {@code result} value; never null
         * @return the result, or empty when the token names none
         */
        public static Optional<Result> fromWire(String token) {
            for (Result result : values()) {
                if (result.wire.equals(token)) {
                    return Optional.of(result);
                }
            }
            return Optional.empty();
        }
    }

    public AttemptRecord {
        taskId = AttemptRecordChecks.requireNonBlank(taskId, "taskId");
        stage = AttemptRecordChecks.requireNonBlank(stage, "stage");
        round = AttemptRecordChecks.requireNonNegative(round, "round");
        startedAt = AttemptRecordChecks.requireNonNull(startedAt, "startedAt");
        checkResults = List.copyOf(checkResults);
        usage = List.copyOf(usage);
        denials = List.copyOf(denials);
        stop = AttemptRecordChecks.requireStopOfResult(result, stop);
        visit = AttemptRecordChecks.requireNonNegative(visit, "visit");
        signal = AttemptRecordChecks.requireSignalOfPass(result, signal);
    }

    /**
     * A round no visit was stamped on yet: its writer builds it, and {@link TaskState} stamps the
     * visit through {@link #inVisit} when it records the round (design D2 of model-task-run-aggregate).
     */
    public AttemptRecord(
            String taskId,
            String stage,
            @Nullable RoundToken roundToken,
            int round,
            Result result,
            Instant startedAt,
            List<CheckResult> checkResults,
            List<ParticipantUsage> usage,
            List<Denial> denials,
            Stop stop,
            Optional<Signal> signal) {
        this(taskId, stage, roundToken, round, result, startedAt, checkResults, usage, denials, stop, 0, signal);
    }

    /**
     * This round stamped with the number of the visit it ran in, nothing else changed (design D2 of
     * model-task-run-aggregate). Called by {@link TaskState} when it records the round.
     *
     * <p>{@code @DoNotMutate} for the JVMTI redefinition limit (hcoles/pitest#1285): PIT's null-return
     * mutation of this method crashes its minion (RUN_ERROR) instead of reaching a test. The method
     * holds no decision; it is covered by TaskStateVisitSpec, which asserts the stamped number and
     * that nothing else changes, and every round writer of TaskState runs through it.
     *
     * @param number the current visit's number; never negative
     * @return the round naming its visit; never null
     */
    @DoNotMutate
    public AttemptRecord inVisit(int number) {
        return new AttemptRecord(
                taskId,
                stage,
                roundToken,
                round,
                result,
                startedAt,
                checkResults,
                usage,
                denials,
                stop,
                number,
                signal);
    }

    /**
     * This round as its consult records it (design D10, D12 of add-decision-arbiter): {@code
     * participant} after the round's own usage entries, so the one fold of the round's usage counts
     * it, and {@code consulted} — the request carrying the consult's recorded outcome — as its stop.
     *
     * <p>{@code @DoNotMutate} for the same limit as {@link #inVisit}: PIT's null-return mutation of
     * this method crashes its minion. The method holds no decision; RecordedConsultSpec and
     * DecisionTransitionSpec assert the round it builds.
     *
     * @param participant the consult's {@code decision} participant entry; never null
     * @param consulted the request with its recorded consult; never null
     * @return the round as its commit records it; never null
     */
    @DoNotMutate
    public AttemptRecord consulted(ParticipantUsage participant, Stop.DecisionNeeded consulted) {
        var entries = new ArrayList<>(usage);
        entries.add(participant);
        return stopped(entries, consulted);
    }

    /**
     * This asking round with {@code offered} as its stop, for a round no consult was issued for: the
     * request with the options its stage's law offers the arbiter (design D8, D16 of
     * add-signal-transitions).
     *
     * @param offered the round's own request as it was offered; never null
     * @return the round with the stop replaced; never null
     */
    AttemptRecord offered(Stop.DecisionNeeded offered) {
        return stopped(usage, offered);
    }

    /**
     * This round with another stop, for {@link #consulted} and {@link #offered}. {@code @DoNotMutate}
     * for the limit {@link #consulted} names; the specs named there cover it, and
     * ArbiterLawOptionSpec covers the round {@link #offered} returns.
     */
    @DoNotMutate
    private AttemptRecord stopped(List<ParticipantUsage> entries, Stop.DecisionNeeded stoppedOn) {
        return new AttemptRecord(
                taskId,
                stage,
                roundToken,
                round,
                result,
                startedAt,
                checkResults,
                entries,
                denials,
                stoppedOn,
                visit,
                signal);
    }
}
