package com.github.oinsio.gnomish.adapter.agent;

import com.github.oinsio.gnomish.domain.pipeline.Signal;
import com.github.oinsio.gnomish.domain.pipeline.SignalSource;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import com.github.oinsio.gnomish.domain.pipeline.StageSignals;
import java.util.List;

/**
 * The signals a round's {@code transform} request offers its executor (design D23 of
 * add-signal-transitions): the names the frozen law lets the stage itself give, as {@code
 * roleInputs.signals} carries them. Every builder of a stage round's request takes them here, so an
 * agent, a program and a command are told the same list.
 *
 * <p>The list is a hint to the executor and never the judge of its answer: the engine judges a given
 * signal against the law itself, through the same {@link StageSignals}.
 *
 * <p>Implements FR5, NFR-S1 of add-signal-transitions.
 */
public final class OfferedSignals {

    private OfferedSignals() {}

    /**
     * The names {@code stage} may give.
     *
     * @param stage the round's stage, from the frozen law; never null
     * @return the names in declaration order; empty when no rule allows the stage a signal
     */
    public static List<String> of(StageDefinition stage) {
        return StageSignals.of(stage, SignalSource.STAGE).stream()
                .map(Signal::name)
                .toList();
    }
}
