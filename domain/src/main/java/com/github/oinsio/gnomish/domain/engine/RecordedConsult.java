package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A consult's outcome as the asking round records it on its {@link Stop.DecisionNeeded} (design D12
 * of add-decision-arbiter, as amended 2026-12-07): who answered — the registry name of the consult
 * executor — with what scope (D8 as amended 2026-12-07), when, and the outcome's kind with its
 * texts. It lands in the asking round's commit with the round's {@code decision} participant entry
 * and the stage's consult count, so the verdict is durable with the budget it spent; the decision ({@link DecisionBuilder#consulted}) and the
 * escalation report ({@link StopEscalation}) are built from it on the live path and on recovery
 * alike, never from the in-memory {@link ConsultOutcome} (crash-consistency.md items 12, 14).
 *
 * <p>No usage rides here: the round's {@code decision} participant entry is the consult's one usage
 * carrier (D10), and no reader of a consult history needs it. The consult's egress denials do ride
 * here, unlike the usage: nothing else in the round record could carry them (design D20 of
 * fix-egress-denial-channel). They are the operator's evidence only: the decision, the escalation
 * report's texts, the tracker render and the consult's log line read the author, scope, instant and
 * outcome and never them.
 *
 * <p>Implements FR5, FR6, FR9, NFR-R1 of add-decision-arbiter; FR20 of fix-egress-denial-channel.
 *
 * @param author the registry name of the executor that answered the consult; never blank
 * @param scope the scope the stage's {@code decisions} section names, read when the consult is
 *     issued (D8 as amended 2026-12-07), so the decision built from this record carries it on the
 *     live path and on recovery alike; never null
 * @param at the instant the consult's outcome was taken, from the run's time source; never null
 * @param outcome the outcome's kind with its texts; never null
 * @param denials the egress denials of the consult's tries, oldest try first; defensively copied,
 *     possibly empty
 */
public record RecordedConsult(String author, DecisionScope scope, Instant at, Outcome outcome, List<Denial> denials) {

    public RecordedConsult {
        author = requireNonBlank(author);
        denials = List.copyOf(denials);
    }

    /**
     * The record of {@code outcome}, answered by {@code author} with {@code scope} at {@code at}: the
     * one mapping from a live consult outcome to its recorded form, dropping the usage the
     * participant entry carries and keeping the consult's denials.
     *
     * @param author the registry name of the consult executor; never blank
     * @param scope the scope of the stage's {@code decisions} section; never null
     * @param at the instant the outcome was taken; never null
     * @param outcome the live consult outcome; never null
     * @return the record; never null
     */
    public static RecordedConsult of(String author, DecisionScope scope, Instant at, ConsultOutcome outcome) {
        Outcome kind =
                switch (outcome) {
                    case ConsultOutcome.Decided decided -> new Decided(decided.chosen(), decided.rationale());
                    case ConsultOutcome.CannotDecide cannot -> new CannotDecide(cannot.reason());
                    case ConsultOutcome.CannotConsult failed -> new CannotConsult(failed.reason());
                };
        return new RecordedConsult(author, scope, at, kind, outcome.denials());
    }

    /** The kind of a recorded consult outcome, with the texts that kind carries. */
    public sealed interface Outcome {}

    /**
     * The consult chose one of the request's options.
     *
     * @param chosen the request's option the consult chose, its text never blank; the law's option
     *     gives its signal (design D8 of add-signal-transitions)
     * @param rationale the consult's reasoning, or {@code null} when it gave none
     */
    public record Decided(ConsultOption chosen, @Nullable UntrustedText rationale) implements Outcome {

        public Decided {
            chosen = requireNonBlank(chosen);
        }
    }

    /**
     * The consult answered with no choice among the request's options.
     *
     * @param reason why no option was chosen; never blank
     */
    public record CannotDecide(UntrustedText reason) implements Outcome {

        public CannotDecide {
            reason = requireNonBlank(reason, "RecordedConsult.CannotDecide.reason");
        }
    }

    /**
     * No answer could be obtained from the consult (NFR-R2).
     *
     * @param reason what failed; never blank
     */
    public record CannotConsult(UntrustedText reason) implements Outcome {

        public CannotConsult {
            reason = requireNonBlank(reason, "RecordedConsult.CannotConsult.reason");
        }
    }

    /**
     * Fails fast on a blank author; a static method because PIT's record filter would exempt a guard
     * in the canonical constructor from the mutation gate.
     */
    private static String requireNonBlank(String author) {
        if (author.isBlank()) {
            throw new IllegalArgumentException("RecordedConsult.author must not be blank");
        }
        return author;
    }

    /** As {@link #requireNonBlank(String)}, for the option a consult chose. */
    private static ConsultOption requireNonBlank(ConsultOption chosen) {
        requireNonBlank(chosen.wording(), "RecordedConsult.Decided.chosen");
        return chosen;
    }

    /** As {@link #requireNonBlank(String)}, for a text an outcome exists to carry. */
    private static UntrustedText requireNonBlank(UntrustedText value, String component) {
        if (value.isBlank()) {
            throw new IllegalArgumentException(component + " must not be blank");
        }
        return value;
    }
}
