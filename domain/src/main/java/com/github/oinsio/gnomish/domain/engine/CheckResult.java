package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.Severity;
import java.time.Duration;
import java.util.List;

/**
 * The outcome of running one verify check: which check ({@link CheckRef}), the
 * {@link Verdict} it reached, and the wall {@code duration} it took. This is the
 * per-check record the engine collects into a stage's verification result and
 * surfaces in telemetry and escalation reports (design D3).
 *
 * <p>A check cannot take negative time, so a negative {@code duration} is rejected;
 * {@link Duration#ZERO} is accepted since a check may complete in no measurable
 * time. Inert value data compared by content.
 *
 * <p>The {@code severity} is the check's declared {@link Severity}, taken from the check when the
 * verify chain records it (design D5 of harden-verification-integrity), never recomputed: every
 * reader that decides on, records or publishes the result — the round's overall verdict, the retry
 * feedback, {@code state.json}, {@code status --json}, the usage report, the tracker publication and
 * the ledger's {@code roundOutcome} line — reads it here. A result no check produced (an
 * executor-reported quality failure) is {@link Severity#BLOCKING}.
 *
 * <p>The {@code denials} are the egress denials of the requests the check made, read where each
 * request's try ended and joined across a pending check's polls (design D14 of
 * fix-egress-denial-channel). They are observability only: {@link #failsStage()}, {@link
 * #advisoryNote()}, the round's overall verdict and the retry feedback read the {@code verdict} and
 * never them (D15); the state mapper and the status report do.
 *
 * <p>Implements FR4 of add-stage-engine; FR6, UX2 of harden-verification-integrity; FR15 of
 * fix-egress-denial-channel.
 *
 * @param checkRef the identity of the check that ran
 * @param verdict the outcome the check reached
 * @param duration the wall time the check took; never negative
 * @param severity whether the check's verdict gates the stage; never null
 * @param denials the egress denials of the check's requests; defensively copied, unmodifiable,
 *     possibly empty
 */
public record CheckResult(
        CheckRef checkRef, Verdict verdict, Duration duration, Severity severity, List<Denial> denials) {

    public CheckResult {
        duration = requireNonNegative(duration, "duration");
        denials = List.copyOf(denials);
    }

    /**
     * Whether this result fails the stage: a non-{@link Verdict.Pass} verdict of a {@link
     * Severity#BLOCKING} check. The one judgement of "does this result gate", read by the verify
     * chain to stop, by the round's overall verdict, by the retry feedback and by the status
     * highlight, so an advisory non-pass counts as passed for control flow everywhere alike (FR6,
     * design D5 of harden-verification-integrity).
     *
     * @return true when the result stops the chain and fails the stage
     */
    public boolean failsStage() {
        return severity == Severity.BLOCKING && !(verdict instanceof Verdict.Pass);
    }

    /**
     * Whether this result is an advisory note: a non-{@link Verdict.Pass} verdict of an {@link
     * Severity#ADVISORY} check, recorded and published tagged advisory but never failing the stage
     * (FR6, UX2 of harden-verification-integrity).
     *
     * @return true when the result is published as an advisory note
     */
    public boolean advisoryNote() {
        return severity == Severity.ADVISORY && !(verdict instanceof Verdict.Pass);
    }

    /**
     * Fails fast on a negative {@code duration}: a check cannot take negative wall
     * time (FR4). Kept as an explicit static method rather than inline in the
     * compact constructor: PIT's record filter suppresses all mutations inside a
     * record's canonical constructor, which would silently exempt this validation
     * from the 100% mutation gate.
     */
    private static Duration requireNonNegative(Duration value, String component) {
        if (value.isNegative()) {
            throw new IllegalArgumentException("CheckResult." + component + " must not be negative");
        }
        return value;
    }
}
