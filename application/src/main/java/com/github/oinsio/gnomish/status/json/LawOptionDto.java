package com.github.oinsio.gnomish.status.json;

/**
 * One option the pipeline's law added to a decision request, in the {@code lawOptions} array beside
 * the gnome's {@code options}, so a reader sees whose each option is and what choosing it does (design
 * D16 of add-signal-transitions).
 *
 * <p>Implements FR9, UX3 of add-signal-transitions.
 *
 * @param text the option's text
 * @param signal the name of the signal the option gives
 */
public record LawOptionDto(String text, String signal) {}
