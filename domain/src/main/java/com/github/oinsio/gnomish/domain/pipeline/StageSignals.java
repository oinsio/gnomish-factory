package com.github.oinsio.gnomish.domain.pipeline;

import java.util.List;

/**
 * The closed list of signals the law lets a source give at a stage (design D5 of
 * add-signal-transitions): the signals of the stage's own transition rules whose {@code by} holds the
 * source, in declaration order. A signal outside the list is no signal of the stage, whoever wrote it.
 *
 * <p>Kept beside {@link StageDefinition} rather than as its method: PIT cannot mutate most methods
 * of a record (hcoles/pitest#1285).
 *
 * <p>Implements FR5, NFR-S1, NFR-S2 of add-signal-transitions.
 */
public final class StageSignals {

    private StageSignals() {}

    /**
     * The signals {@code source} may give at {@code stage}.
     *
     * @param stage the stage whose rules are read; never null
     * @param source who would give the signal; never null
     * @return the signals in declaration order, empty when no rule allows the source; unmodifiable
     */
    public static List<Signal> of(StageDefinition stage, SignalSource source) {
        return stage.transitionRules().stream()
                .filter(rule -> rule.sources().contains(source))
                .map(TransitionRule::signal)
                .toList();
    }
}
