package com.github.oinsio.gnomish.domain.pipeline;

import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * One transition rule of a stage (glossary "Transition rule"; design D1 of add-signal-transitions):
 * an entry of the manifest's {@code on:} map. On its {@link #signal()}, given by one of its {@link
 * #sources()}, the task goes to {@link #target()} in place of the stage's exit. The stage the rule
 * belongs to is the {@link StageDefinition} that carries it.
 *
 * <p>Inert data like {@link StageDefinition}: that the target is a declared stage, that the sources
 * are not empty, that the limit is at least 1 and that an option is declared exactly when the
 * sources hold {@link SignalSource#ARBITER} are the load checks' concern, reported as located
 * {@link ConfigError}s, never a throwing constructor.
 *
 * <p>Implements FR1 of add-signal-transitions.
 *
 * @param signal the signal the rule answers, the {@code on:} key
 * @param target the name of the stage the task goes to, the rule's {@code goto}
 * @param sources the sources allowed to give the signal, the rule's {@code by}; copied and
 *     unmodifiable
 * @param limit the rule's own {@code limit}, or {@code null} when it declares none and the
 *     configured rule limit applies
 * @param option the text offered to the arbiter, the rule's {@code option}, or {@code null} when it
 *     declares none
 */
public record TransitionRule(
        Signal signal,
        String target,
        Set<SignalSource> sources,
        @Nullable Integer limit,
        @Nullable String option) {

    public TransitionRule {
        sources = Set.copyOf(sources);
    }
}
