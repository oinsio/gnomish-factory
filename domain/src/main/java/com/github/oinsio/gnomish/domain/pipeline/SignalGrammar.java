package com.github.oinsio.gnomish.domain.pipeline;

import java.util.regex.Pattern;

/**
 * The one grammar of a signal name (design D1 of add-signal-transitions as amended). It is closed so
 * that every source the law allows can give every declared name: a human as one word of a reply line,
 * an executor as one value of a closed enumeration.
 *
 * <p>{@link Signal} refuses in its constructor what {@link #admits} does not admit. A reader of text
 * that is not trusted to be a name asks {@link #admits} first and reports the fault in its own form.
 * The rule stands beside the record and not in it, because PIT mutates neither a record's canonical
 * constructor nor, reliably, its static methods (hcoles/pitest#1285).
 *
 * <p>Implements FR1, UX1 of add-signal-transitions.
 */
public final class SignalGrammar {

    /** The grammar in words, for the text of every refusal. */
    public static final String STATEMENT = "a signal name consists of lowercase letters, digits and hyphens, begins"
            + " with a letter or a digit and is at most 64 characters long";

    private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");

    private SignalGrammar() {}

    /**
     * Whether {@code name} is a signal name.
     *
     * @param name the text to judge; never null
     * @return true exactly when {@link Signal} can be built with {@code name}
     */
    public static boolean admits(String name) {
        return NAME.matcher(name).matches();
    }

    /** {@code name}, refused outside the grammar. The refusal does not repeat the name: it may be branch content. */
    static String requireAdmitted(String name) {
        if (!admits(name)) {
            throw new IllegalArgumentException("Signal.name is not a signal name: " + STATEMENT);
        }
        return name;
    }
}
