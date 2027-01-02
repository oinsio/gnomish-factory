package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The data-only reason a task was escalated, one of seven kinds:
 * {@link AttemptsExhausted}, {@link DecisionNeeded}, {@link CannotVerify},
 * {@link PipelineMismatch}, {@link CannotExecute}, {@link BudgetExhausted},
 * {@link TransitionStopped}. Carried inside
 * {@link TaskOutcome.Escalated}; a caller switches exhaustively over the sealed
 * variants to render the escalation.
 *
 * <p>A report is a value the caller acts on, not a control-flow signal (design D1);
 * it carries no behaviour or rendering method — rendering is a later concern that
 * combines the outcome with its final {@code TaskState}. Each variant holds only
 * the data <em>not</em> already in the final state (the current stage and the
 * recorded attempt history live in {@code finalState}), so the outcome and its
 * final state alone describe the escalation (UX1). Inert value data compared by
 * content.
 *
 * <p>Implements FR10 of add-stage-engine; FR7 of define-executor-contract; FR7 of
 * add-signal-transitions.
 */
public sealed interface EscalationReport
        permits EscalationReport.AttemptsExhausted,
                EscalationReport.DecisionNeeded,
                EscalationReport.CannotVerify,
                EscalationReport.PipelineMismatch,
                EscalationReport.CannotExecute,
                EscalationReport.BudgetExhausted,
                EscalationReport.TransitionStopped {

    /**
     * The resolved attempt {@code limit} was hit (FR5): every allowed stage attempt
     * failed quality. The findings history of all attempts lives in
     * {@code finalState.attempts} and is not duplicated here. {@code limit} must be
     * at least one — a limit below one permits no attempts and makes no sense.
     *
     * <p>Implements FR10 of add-stage-engine.
     *
     * @param limit the resolved attempt limit that was reached; at least one
     */
    record AttemptsExhausted(int limit) implements EscalationReport {

        public AttemptsExhausted {
            limit = requireAtLeastOne(limit, "limit");
        }

        /**
         * Fails fast on a limit below one: an exhausted-attempts report implies at
         * least one attempt was permitted (FR5). Kept as an explicit static method
         * rather than inline in the compact constructor: PIT's record filter
         * suppresses all mutations inside a record's canonical constructor, which
         * would silently exempt this validation from the 100% mutation gate.
         */
        private static int requireAtLeastOne(int value, String component) {
            if (value < 1) {
                throw new IllegalArgumentException(
                        "EscalationReport.AttemptsExhausted." + component + " must be at least 1");
            }
            return value;
        }
    }

    /**
     * The gnome asked a human (FR6, design D6): a {@code question} and its
     * {@code options}, the executor's {@link ExecutionResult.DecisionRequest} data (minus usage and
     * trace) with the options the stage's law offers its arbiter beside them. {@code question} is required non-blank — a
     * decision that asks nothing cannot be answered. {@code options} are carried
     * verbatim and may be empty (an open-ended
     * question offers no fixed choices). {@code consults} and {@code capReached} are the
     * escalation's, never the request's (FR6, NFR-C1 of add-decision-arbiter; D12): a
     * decision that answers the request records the question and options only.
     *
     * <p>Implements FR10 of add-stage-engine; FR6, NFR-C1, NFR-R1 of add-decision-arbiter.
     *
     * @param question what the human must decide; never blank
     * @param options the candidate answers with their origin: the gnome's own and those the
     *     stage's law added for its arbiter (FR9, UX3 of add-signal-transitions); possibly empty
     * @param consults the arbiter consults that preceded the escalation, each as the asking
     *     round recorded it, oldest first; empty when no arbiter was asked (the convenience
     *     constructors); defensively copied, unmodifiable
     * @param capReached the spent decision cap with the stage's consult history when the cap
     *     kept the arbiter from being asked, or {@code null} (the convenience constructors)
     */
    record DecisionNeeded(
            UntrustedText question,
            ConsultOptions options,
            List<RecordedConsult> consults,
            @Nullable DecisionCapReached capReached)
            implements EscalationReport {

        public DecisionNeeded {
            question = requireNonBlank(question, "EscalationReport.DecisionNeeded.question");
            consults = List.copyOf(consults);
        }

        /** A request no arbiter was asked about, as a decision that answers it records it. */
        public DecisionNeeded(UntrustedText question, ConsultOptions options) {
            this(question, options, List.of(), null);
        }

        /** A request no decision cap was spent for, with the consults that preceded it. */
        public DecisionNeeded(UntrustedText question, ConsultOptions options, List<RecordedConsult> consults) {
            this(question, options, consults, null);
        }
    }

    /**
     * An infrastructure failure prevented verifying a check (FR4): a verdict could
     * not be obtained. {@code check} names which verify-list check could not be
     * verified; {@code reason} and {@code details} mirror {@link Verdict.CannotVerify}.
     * {@code reason} is required non-blank; {@code details} holds a preserved stack
     * trace when an adapter threw (NFR-O1) and may be empty when there is none.
     *
     * <p>Implements FR10 of add-stage-engine.
     *
     * @param check the verify-list check that could not be verified; never null
     * @param reason why the verdict could not be obtained; never blank
     * @param details a preserved stack trace or extra detail; never null, may be empty
     */
    record CannotVerify(CheckRef check, UntrustedText reason, UntrustedText details) implements EscalationReport {

        public CannotVerify {
            reason = requireNonBlank(reason, "EscalationReport.CannotVerify.reason");
        }
    }

    /**
     * The recorded task no longer matches what this run would execute (FR9): its {@link MismatchCause} is
     * a recorded position naming a stage the pipeline no longer declares, or an executor whose current
     * describe version differs from the version pinned by the task's first round that ran it (FR13 of define-executor-contract, design D11). Both
     * are found by the engine pre-flight before any round, and both need a fix of the law or the image
     * followed by a bare retry.
     *
     * <p>Implements FR10 of add-stage-engine; FR13 of define-executor-contract.
     *
     * @param cause what no longer matches; never null
     */
    record PipelineMismatch(MismatchCause cause) implements EscalationReport {}

    /**
     * An executor infrastructure failure prevented running the stage (FR10): no
     * attempt was burned and no round was recorded. {@code cause} holds the
     * preserved stack trace (NFR-O1) and is required non-blank, since a report with
     * no cause cannot be diagnosed.
     *
     * <p>{@code denials} holds the egress denials drained from the environment of the
     * round that could not execute (FR1 of fix-denial-attribution-durability): such a round
     * leaves no {@link AttemptRecord}, so this report is their only place to land. They change
     * no classification, and an executor with no execution environment reports none.
     *
     * <p>Implements FR10 of add-stage-engine; FR1 of fix-denial-attribution-durability.
     *
     * @param cause the failure detail, stack trace preserved; never blank
     * @param denials the egress denials of the round that could not execute; defensively
     *     copied, unmodifiable, possibly empty; never an input to any verdict
     */
    record CannotExecute(UntrustedText cause, List<Denial> denials) implements EscalationReport {

        public CannotExecute {
            cause = requireNonBlank(cause, "EscalationReport.CannotExecute.cause");
            denials = List.copyOf(denials);
        }
    }

    /**
     * A round ended {@code failed/limit} (FR7 of define-executor-contract): a bound of the stage —
     * turns, tokens, money — was reached. No attempt was burned; the round itself is recorded with
     * its usage, and its record carries the matching {@link Stop.BudgetExhausted}, so a pickup that
     * sees the round re-raises this report instead of running another paid round (design D11, D17;
     * item 12 of crash-consistency.md). {@code bound} names the bound that was hit — the
     * executor's own reason when the executor reported the stop — and is required non-blank, since
     * a budget report that names no bound tells the operator nothing to weigh.
     *
     * <p>Implements FR7 of define-executor-contract.
     *
     * @param bound the text naming the bound that was reached; never blank
     */
    record BudgetExhausted(UntrustedText bound) implements EscalationReport {

        public BudgetExhausted {
            bound = requireNonBlank(bound, "EscalationReport.BudgetExhausted.bound");
        }
    }

    /**
     * A signalled transition was not taken (design D6, D10, D11 of add-signal-transitions): one more
     * transition of {@code rule} would exceed a limit, or the rule's findings made no progress. A
     * human decides what follows, so a bare return leaves the question open and the task parks as an
     * escalation (design D8 of model-task-run-aggregate). {@code transitions} are the signalled
     * transitions taken since the last human act, each as the visit it opened — its number, and in
     * its reason the rule and the source — oldest first; the stage and the round live in {@code
     * finalState}. Built from a refusal by {@link TransitionStoppedReport#of}.
     *
     * <p>Implements FR7 of add-signal-transitions.
     *
     * @param rule the rule whose transition was not taken; never null
     * @param reason why it was not taken; never null
     * @param limit the resolved value of the limit that stopped it, for no progress the number of
     *     firings in a row; never negative
     * @param transitions the visits the transitions since the last human act opened, each {@link
     *     VisitOpening#SIGNALLED}, oldest first; defensively copied, unmodifiable, possibly empty
     * @param findings the findings of the refused firing that repeat (FR14): present exactly when the
     *     reason is {@link Reason#NO_PROGRESS}; defensively copied, unmodifiable
     */
    record TransitionStopped(
            RuleRef rule, Reason reason, int limit, List<StageVisit> transitions, List<VerdictAnswer.Result> findings)
            implements EscalationReport {

        /**
         * Why a transition was not taken, with the one word both wire forms of the report write it
         * with ({@link #wire()}, read back through {@link #fromWire}): the state file's and the status
         * document's. The state file is a persisted format, so a word is never renamed.
         */
        public enum Reason {
            /** One more would exceed the rule's limit (glossary "Rule limit"). */
            RULE_LIMIT("ruleLimit"),
            /** One more would exceed the task's limit, over every rule (glossary "Task limit"). */
            TASK_LIMIT("taskLimit"),
            /** One blocking finding was in each of the rule's last three firings (design D10). */
            NO_PROGRESS("noProgress");

            private final String wire;

            Reason(String wire) {
                this.wire = wire;
            }

            /** The word the wire forms spell this reason with. */
            public String wire() {
                return wire;
            }

            /**
             * The reason {@code token} names, compared exactly (no case folding).
             *
             * @param token a reason word read off a document; never null
             * @return the reason, or empty when the token names none
             */
            public static Optional<Reason> fromWire(String token) {
                for (Reason reason : values()) {
                    if (reason.wire.equals(token)) {
                        return Optional.of(reason);
                    }
                }
                return Optional.empty();
            }
        }

        public TransitionStopped {
            limit = requireNonNegative(limit, "EscalationReport.TransitionStopped.limit");
            transitions = List.copyOf(transitions);
            findings = requireOfNoProgress(findings, reason);
        }

        /** The stop on a spent rule or task limit, which names no finding. */
        public TransitionStopped(RuleRef rule, Reason reason, int limit, List<StageVisit> transitions) {
            this(rule, reason, limit, transitions, List.of());
        }
    }

    /**
     * The findings copied, refused unless they stand beside the reason that names them: a stop for no
     * progress names at least one, a spent limit none. An explicit static method for the reason {@link
     * #requireNonBlank} is one.
     */
    private static List<VerdictAnswer.Result> requireOfNoProgress(
            List<VerdictAnswer.Result> findings, TransitionStopped.Reason reason) {
        boolean named = reason == TransitionStopped.Reason.NO_PROGRESS;
        if (findings.isEmpty() == named) {
            throw new IllegalArgumentException("EscalationReport.TransitionStopped.findings must be "
                    + (named ? "present" : "empty") + ", got the reason " + reason.wire());
        }
        return List.copyOf(findings);
    }

    /**
     * Fails fast on a negative count. An explicit static method for the reason {@link
     * #requireNonBlank} is one.
     */
    private static int requireNonNegative(int value, String component) {
        if (value < 0) {
            throw new IllegalArgumentException(component + " must not be negative, got " + value);
        }
        return value;
    }

    /**
     * Fails fast on a blank text a report exists to carry. Kept as an explicit static method
     * rather than inline in the compact constructors: PIT's record filter suppresses all mutations
     * inside a record's canonical constructor, which would silently exempt this validation from the
     * 100% mutation gate.
     */
    private static UntrustedText requireNonBlank(UntrustedText value, String component) {
        if (value.isBlank()) {
            throw new IllegalArgumentException(component + " must not be blank");
        }
        return value;
    }
}
