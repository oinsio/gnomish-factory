package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.Signal;
import java.util.List;

/**
 * The signal a stage's round ended with, once the law was asked (design D5 of
 * add-signal-transitions): {@link SignalAdmission} is its one maker, and it takes the signal from the
 * stage's own transition rule, never from the text the executor wrote. The round's verify chain still
 * decides whether the signal counts: the signal of a round that fails verification is ignored.
 *
 * <p>Implements FR5, NFR-S1 of add-signal-transitions.
 *
 * @param signal the signal, as the law declares it; never null
 * @param findings the results of the SARIF log written with the signal, in the order written;
 *     defensively copied, unmodifiable, possibly empty
 */
public record RoundSignal(Signal signal, List<VerdictAnswer.Result> findings) {

    public RoundSignal {
        findings = List.copyOf(findings);
    }
}
