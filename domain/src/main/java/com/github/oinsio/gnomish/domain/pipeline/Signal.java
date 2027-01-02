package com.github.oinsio.gnomish.domain.pipeline;

/**
 * A signal (glossary "Signal"): a name from the closed set the law declares, by which a stage, the
 * arbiter or a human says how a stage ended. It is not a stage name and not an engine event; where
 * the task goes on it is its {@link TransitionRule}'s target, never the signal's own content
 * (design D1 of add-signal-transitions).
 *
 * <p>Its name follows the one grammar of {@link SignalGrammar}; a signal under any other name does not
 * exist. That a name is declared for a stage is judged at load and at the answer, not here.
 *
 * <p>Implements FR1 of add-signal-transitions.
 *
 * @param name the signal's name, as the manifest's {@code on:} key spells it
 */
public record Signal(String name) {

    /**
     * @throws IllegalArgumentException if {@link SignalGrammar#admits} does not admit {@code name}
     */
    public Signal {
        name = SignalGrammar.requireAdmitted(name);
    }
}
