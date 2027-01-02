package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.Signal;
import com.github.oinsio.gnomish.domain.pipeline.SignalSource;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import com.github.oinsio.gnomish.domain.pipeline.StageSignals;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Whether the law lets a stage give the signal its executor wrote (design D5 of
 * add-signal-transitions), the one place that decides it for every executor and for a round read again
 * after a crash. The name must be exactly one of the signals the stage's own rules allow the {@code
 * stage} source ({@link StageSignals}). A listed name lets the round proceed to its verify chain with
 * the law's own {@link Signal}. Any other name is a malformed answer: the round burns an attempt, and
 * its finding tells the next attempt which signals the stage may give.
 *
 * <p>Implements FR5, NFR-S1 of add-signal-transitions.
 */
final class SignalAdmission {

    /** The longest excerpt of the executor's name a refusal quotes. */
    private static final int EXCERPT_CHARS = 256;

    private SignalAdmission() {}

    /**
     * The accounting of a completed round that gave {@code reply}.
     *
     * @param reply the signal answer as the executor wrote it; never null
     * @param stage the stage the round ran; never null
     * @return proceed with the admitted signal, or a burned attempt with the refusal; never null
     */
    static AttemptAccounting of(ExecutionResult.SignalReply reply, StageDefinition stage) {
        List<Signal> allowed = StageSignals.of(stage, SignalSource.STAGE);
        for (Signal signal : allowed) {
            // Compared inside the carrier, so the executor's text does not leave it.
            if (UntrustedText.factory(signal.name()).equals(reply.name())) {
                return new AttemptAccounting.Proceed(Optional.of(new RoundSignal(signal, reply.findings())));
            }
        }
        return new AttemptAccounting.BurnAttempt(List.of(new Finding(refusal(reply.name(), allowed), null, null)));
    }

    private static String refusal(UntrustedText name, List<Signal> allowed) {
        String may = allowed.isEmpty()
                ? "no signal"
                : allowed.stream()
                        .map(signal -> "'" + signal.name() + "'")
                        .collect(Collectors.joining(", ", "only ", ""));
        return "the answer gives the signal '" + name.excerpt(EXCERPT_CHARS)
                + "', which this stage may not give; it may give " + may;
    }
}
