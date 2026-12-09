package com.github.oinsio.gnomish.app.port.tracker;

/**
 * The finished text a human reads on a condition task, rendered by the core and handed to {@code
 * recordCondition} beside the structural record (UX1 of add-subscription-limit-gate): the title that
 * names the executor, the account, the limit and the reset time, and the text that says how to end
 * the hold. The port carries finished text and structural fields, never a model it renders itself
 * ({@link Tracker}); the adapter places the record where it can read it back and the text where a
 * human reads it.
 *
 * <p>A type of its own rather than two {@code String} parameters, which a caller could transpose.
 *
 * <p>Inert value data compared by content.
 *
 * <p>Implements FR16, UX1 of add-subscription-limit-gate.
 *
 * @param title the condition task's title; never blank
 * @param text the condition task's human-readable text; never blank
 */
public record ConditionText(String title, String text) {

    public ConditionText {
        title = requireNonBlank(title, "title");
        text = requireNonBlank(text, "text");
    }

    /**
     * Fails fast on a blank component. Kept as an explicit static method rather than inline in the
     * compact constructor: PIT's record filter suppresses all mutations inside a record's canonical
     * constructor, which would silently exempt this validation from the 100% mutation gate.
     */
    private static String requireNonBlank(String value, String component) {
        if (value.isBlank()) {
            throw new IllegalArgumentException("ConditionText." + component + " must not be blank");
        }
        return value;
    }
}
