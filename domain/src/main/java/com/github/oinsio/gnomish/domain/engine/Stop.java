package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.DoNotMutate;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import org.jspecify.annotations.Nullable;

/**
 * The stop a recorded round carries — the content of the escalation the engine raises from that
 * round, kept on the {@link AttemptRecord} itself so it becomes durable in the same round commit
 * as the result that produced it (design D3). {@link None} for every round that raised no stop
 * (a pass, a quality failure, and any record read from a tip that predates the stop); {@link
 * DecisionNeeded} for a {@code DECISION_NEEDED} round, carrying the executor's question and
 * options; {@link CannotVerify} for a {@code CANNOT_VERIFY} round, carrying the check that could
 * not reach a verdict with its reason and details; {@link BudgetExhausted} for a {@code
 * BUDGET_EXHAUSTED} round, carrying the bound the round reached. Every text is an {@link UntrustedText} carrier:
 * it is the gnome's or a check's own output.
 *
 * <p>Because the stop rides the round record, a lost park commit loses nothing the next run needs:
 * the engine re-escalates from the record (FR6, task 1.4), the same shape a spent attempt limit
 * already has.
 *
 * <p>Implements FR5 of make-checkpoint-gate-durable; FR7 of define-executor-contract; FR9 of
 * add-signal-transitions.
 */
public sealed interface Stop permits Stop.None, Stop.DecisionNeeded, Stop.CannotVerify, Stop.BudgetExhausted {

    /**
     * The stop of a round that raised none.
     *
     * @return the {@link None} stop; never null
     */
    static Stop none() {
        return new None();
    }

    /** No stop: the round passed, failed on quality, or predates the stop on the record. */
    record None() implements Stop {}

    /**
     * The executor asked a human before any check ran; the question and its options verbatim
     * (FR5), and the stage arbiter's recorded consult of it when one was issued (design D12 of
     * add-decision-arbiter, as amended 2026-12-07): the consult's outcome rides the round record as
     * the stop does, so a lost decision or park after the asking round's commit loses no verdict.
     * Absent when no consult was issued — the stage has no arbiter, or its cap was reached — and on
     * every round recorded before the field existed.
     *
     * @param question the question the executor asked; never blank
     * @param options the answer options with their origin: the gnome's own and, once the asking
     *     round is routed, those the stage's law added for its arbiter (design D8, D16 of
     *     add-signal-transitions); possibly empty
     * @param consult the arbiter's recorded consult of this request, or {@code null} when none was
     *     issued
     */
    record DecisionNeeded(
            UntrustedText question,
            ConsultOptions options,
            @Nullable RecordedConsult consult) implements Stop {

        public DecisionNeeded {
            question = requireNonBlank(question, "Stop.DecisionNeeded.question");
        }

        /** A request no consult was issued for. */
        public DecisionNeeded(UntrustedText question, ConsultOptions options) {
            this(question, options, null);
        }

        /**
         * This request with the list {@code stage}'s arbiter chooses from ({@link
         * ConsultOptions#offeredAt}), the question and the consult unchanged.
         *
         * <p>{@code @DoNotMutate} for the JVMTI redefinition limit (hcoles/pitest#1285): PIT's
         * null-return mutation of this method crashes its minion (RUN_ERROR) instead of reaching a
         * test. The method holds no decision; ArbiterLawOptionSpec asserts the request it builds, and
         * ConsultOptionsSpec the list.
         *
         * @param stage the stage whose round asked; never null
         * @return the request as the consult offers it, the round records it and a report shows it;
         *     never null
         */
        @DoNotMutate
        DecisionNeeded offeredAt(StageDefinition stage) {
            return new DecisionNeeded(question, options.offeredAt(stage), consult);
        }

        /**
         * This request with {@code recorded} as its consult, the question and options unchanged — the
         * stop the asking round is committed with once its consult answered (D12).
         *
         * @param recorded the consult's recorded outcome; never null
         * @return the stop carrying the consult; never null
         */
        public DecisionNeeded consulted(RecordedConsult recorded) {
            return new DecisionNeeded(question, options, recorded);
        }
    }

    /**
     * The verify chain could not reach a verdict; the check that broke it, with the reason and
     * details its verdict carried (FR5).
     *
     * @param check the check whose verdict could not be obtained; never null
     * @param reason why the verdict could not be obtained; never blank
     * @param details the check's supporting detail; possibly blank
     */
    record CannotVerify(CheckRef check, UntrustedText reason, UntrustedText details) implements Stop {

        public CannotVerify {
            reason = requireNonBlank(reason, "Stop.CannotVerify.reason");
        }
    }

    /**
     * The round ended {@code failed/limit}: a bound of the stage was reached (FR7 of
     * define-executor-contract). Riding the round record is what keeps the budget verdict in the
     * round's own commit — a pickup that sees the round re-raises the stop instead of running
     * another paid round (design D11, D17; item 12 of crash-consistency.md).
     *
     * @param bound the text naming the bound that was reached; never blank
     */
    record BudgetExhausted(UntrustedText bound) implements Stop {

        public BudgetExhausted {
            bound = requireNonBlank(bound, "Stop.BudgetExhausted.bound");
        }
    }

    /**
     * Fails fast on a blank text the stop exists to carry. Kept as an explicit static method
     * rather than inline in the compact constructors: PIT's record filter suppresses all mutations
     * inside a record's canonical constructor, which would silently exempt this validation from
     * the mutation gate.
     */
    private static UntrustedText requireNonBlank(UntrustedText value, String component) {
        if (value.isBlank()) {
            throw new IllegalArgumentException(component + " must not be blank");
        }
        return value;
    }
}
