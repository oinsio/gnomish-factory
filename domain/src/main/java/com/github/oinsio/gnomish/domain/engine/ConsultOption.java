package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.Signal;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;

/**
 * One option of a decision request with its origin (glossary "Consult option"; design D8, D16 of
 * add-signal-transitions): {@link Gnome}, an answer the gnome offered with its question, or {@link
 * Law}, the answer a transition rule of the stage adds for its arbiter. The origin decides what a
 * choice means: a gnome's option is an ordinary decision, and the law's gives the signal of its rule.
 *
 * <p>Inert data; {@link ConsultOptions} builds the law's options and orders the list.
 *
 * <p>Implements FR9, NFR-S1 of add-signal-transitions.
 */
public sealed interface ConsultOption permits ConsultOption.Gnome, ConsultOption.Law {

    /**
     * The text the option is offered, chosen and shown by.
     *
     * @return the text; never null
     */
    UntrustedText wording();

    /**
     * An answer the gnome offered with its question.
     *
     * @param wording the gnome's own words; never null
     */
    record Gnome(UntrustedText wording) implements ConsultOption {}

    /**
     * The answer a transition rule of the stage adds: its {@code option} text and its signal.
     *
     * @param wording the rule's {@code option} text; never null
     * @param signal the signal a choice of this option gives; never null
     */
    record Law(UntrustedText wording, Signal signal) implements ConsultOption {}
}
