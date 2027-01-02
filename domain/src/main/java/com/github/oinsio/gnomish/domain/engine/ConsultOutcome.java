package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The mapped result of one arbiter consult (glossary "Arbiter"; design D2, D4 of
 * add-decision-arbiter), one of exactly three sealed variants so the engine's NeedsDecision
 * transition switches over it exhaustively: {@link Decided} — the consult chose one of the
 * request's own options; {@link CannotDecide} — the consult answered, but with no choice among the
 * options (a statement about the fork, which goes to a human); {@link CannotConsult} — no answer
 * could be obtained at all, an infrastructure failure of the consult (NFR-R2), which is neither of
 * the other two and is retried before it falls back to the human park with a "cannot consult"
 * report. The split mirrors a check's {@link Verdict}: {@code CannotDecide} is the arbiter's word,
 * {@code CannotConsult} the {@link Verdict.CannotVerify} of the consult.
 *
 * <p>Every variant carries the consult's usage, the {@code decision} participant entry of the round
 * (design D10), reported or absent, never fabricated. The variants only model the outcome; the one
 * mapping of a contract result onto them classifies (task 3.1).
 *
 * <p>Every variant also carries the consult's egress denials beside its usage: those of every try of
 * the consult, oldest try first, read where each try ended (design D20 of fix-egress-denial-channel).
 * They are the operator's evidence only: no transition, decision, gnome-facing text or tracker render
 * reads them; {@link RecordedConsult#of} keeps them on the asking round's record.
 *
 * <p>Implements FR4, NFR-R2 of add-decision-arbiter; FR20 of fix-egress-denial-channel.
 */
public sealed interface ConsultOutcome {

    /**
     * The consult's executor usage.
     *
     * @return the usage; never null
     */
    ExecutorUsage usage();

    /**
     * The egress denials of the consult's tries, oldest try first.
     *
     * @return the denials; unmodifiable, possibly empty, never null
     */
    List<Denial> denials();

    /**
     * The consult chose one of the request's options. {@code chosen} is the request's own option,
     * never the arbiter's echo of it, so the decision the engine records names exactly one of the
     * options it was asked about (D4). Its origin says whether the choice gives a signal (design D8 of
     * add-signal-transitions).
     *
     * @param chosen the request's option the consult chose; never blank
     * @param rationale the consult's reasoning, or {@code null} when it gave none
     * @param usage the consult's usage; never null
     * @param denials the egress denials of the consult's tries; defensively copied, possibly empty
     */
    record Decided(ConsultOption chosen, @Nullable UntrustedText rationale, ExecutorUsage usage, List<Denial> denials)
            implements ConsultOutcome {

        public Decided {
            chosen = requireNonBlank(chosen);
            denials = List.copyOf(denials);
        }
    }

    /**
     * The consult answered with no choice among the request's options: no answer, another answer
     * kind, a choice outside the options, or a non-infrastructure failure (D4).
     *
     * @param reason why no option was chosen; never blank
     * @param usage the consult's usage; never null
     * @param denials the egress denials of the consult's tries; defensively copied, possibly empty
     */
    record CannotDecide(UntrustedText reason, ExecutorUsage usage, List<Denial> denials) implements ConsultOutcome {

        public CannotDecide {
            reason = requireNonBlank(reason, "ConsultOutcome.CannotDecide.reason");
            denials = List.copyOf(denials);
        }
    }

    /**
     * No answer could be obtained: the consult failed for infrastructure reasons — a timeout, a
     * transport error, a process failure, an answer the contract's reader refused as malformed (no
     * result, D4 as amended 2026-12-07), or no arbiter bound to the run (NFR-R2).
     *
     * @param reason what failed; never blank
     * @param usage the consult's usage; never null
     * @param denials the egress denials of the consult's tries; defensively copied, possibly empty
     */
    record CannotConsult(UntrustedText reason, ExecutorUsage usage, List<Denial> denials) implements ConsultOutcome {

        public CannotConsult {
            reason = requireNonBlank(reason, "ConsultOutcome.CannotConsult.reason");
            denials = List.copyOf(denials);
        }
    }

    /** As {@link #requireNonBlank(UntrustedText, String)}, for the option a consult chose. */
    private static ConsultOption requireNonBlank(ConsultOption chosen) {
        requireNonBlank(chosen.wording(), "ConsultOutcome.Decided.chosen");
        return chosen;
    }

    /**
     * Fails fast on a blank text a variant exists to carry. An explicit static method rather than
     * inline in the compact constructors: PIT's record filter suppresses all mutations inside a
     * record's canonical constructor, which would silently exempt this validation from the gate.
     */
    private static UntrustedText requireNonBlank(UntrustedText value, String component) {
        if (value.isBlank()) {
            throw new IllegalArgumentException(component + " must not be blank");
        }
        return value;
    }
}
