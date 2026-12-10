package com.github.oinsio.gnomish.domain.engine;

import java.util.List;
import java.util.Locale;

/**
 * The model families a provider hold covers (design D2 of add-subscription-limit-gate), and the
 * one owner of the question "does this scope cover this model id". The round gate and the closer
 * take a {@code ModelScope}, never a list of strings, so no second spelling of the match exists.
 *
 * <p>An entry covers a configured model id that equals it, or that contains it as a run of whole
 * {@code -}-delimited segments: {@code opus} covers {@code claude-opus-5-5} and {@code opus}, not
 * {@code claude-sonnet-5-5} and not {@code claude-opuslike-1}; {@code claude-opus} covers {@code
 * claude-opus-5-5}. Both sides are compared folded to lower case ({@link Locale#ROOT}): the wire
 * admits upper-case letters in a family word, and a hold that failed to cover its own model only
 * because of case would let the next round run into the same limit. An empty scope covers every
 * model.
 *
 * <p>Implements FR3 of add-subscription-limit-gate.
 *
 * @param families the family words, as the executor reported them; empty for every model
 */
public record ModelScope(List<String> families) {

    /** The scope that covers every model. */
    public static final ModelScope ALL = new ModelScope(List.of());

    private static final String SEPARATOR = "-";

    /** Copies the families and refuses a blank one, which would name no segment. */
    public ModelScope {
        families = List.copyOf(families);
        for (String family : families) {
            if (family.isBlank()) {
                throw new IllegalArgumentException("a model scope entry is a non-blank family word");
            }
        }
    }

    /**
     * Answers whether this scope covers a configured model id.
     *
     * @param modelId the model id a stage or executor is configured with
     * @return {@code true} when the scope is empty, or one entry equals the id or is a run of its
     *     {@code -}-delimited segments, compared without regard to case
     */
    public boolean covers(String modelId) {
        if (families.isEmpty()) {
            return true;
        }
        String segments = SEPARATOR + modelId.toLowerCase(Locale.ROOT) + SEPARATOR;
        for (String family : families) {
            if (segments.contains(SEPARATOR + family.toLowerCase(Locale.ROOT) + SEPARATOR)) {
                return true;
            }
        }
        return false;
    }
}
