package com.github.oinsio.gnomish.adapter.git.state;

import org.jspecify.annotations.Nullable;

/**
 * One option the law added to a decision request, in the {@code lawOptions} array beside the gnome's
 * {@code options}: the option's text and the signal choosing it gives (design D16 of
 * add-signal-transitions). One wire form for every holder of the list: a round's stop in {@code
 * state.json}, a parked question and a decision in {@code task.json}. Both fields are nullable only
 * for the reader: {@link StateLawOptionMapper} refuses an entry that lacks one, naming the field.
 *
 * <p>Implements FR9, NFR-R1 of add-signal-transitions.
 *
 * @param text the option's text; required
 * @param signal the name of the signal the option gives; required
 */
public record StateLawOptionDto(
        @Nullable String text, @Nullable String signal) {}
