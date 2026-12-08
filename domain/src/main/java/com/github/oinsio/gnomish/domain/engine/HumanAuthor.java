package com.github.oinsio.gnomish.domain.engine;

import org.jspecify.annotations.Nullable;

/**
 * The two authors a human's decision is recorded under, and the one judgement of who wrote a
 * decision (design D9 as amended 2026-12-07, point (d), of add-decision-arbiter): a reply the
 * tracker carried to a {@code take} is authored {@link #TRACKER}, a {@code --decision} handed to a
 * manual {@code run} is authored {@link #OPERATOR}, and an arbiter's decision carries its consult
 * executor's registry name.
 *
 * <p>A decision is an arbiter's when its author is present and is neither token ({@link
 * #arbiterWrote}); a record with no author, written before decisions were attributed, is a
 * human's. The judgement reads the record alone, never the current law, so an arbiter renamed
 * between its decision and a pickup still owns the decision. The law loader refuses an executor
 * declared under either token ({@link #isToken}), so no registry name can read as a human's.
 *
 * <p>Implements FR8, FR9 of add-decision-arbiter.
 */
public enum HumanAuthor {
    /** A reply a human posted on the tracker, recorded by a {@code take} resume. */
    TRACKER("tracker"),
    /** A decision the operator handed a manual {@code run} with {@code --decision}. */
    OPERATOR("operator");

    private final String token;

    HumanAuthor(String token) {
        this.token = token;
    }

    /**
     * The author token the decision record carries.
     *
     * @return the token; never blank
     */
    public String token() {
        return token;
    }

    /**
     * Whether {@code name} is a human author's token — a name no executor may be declared under.
     *
     * @param name the name to judge; never null
     * @return {@code true} for {@code tracker} and {@code operator}, exactly as spelled
     */
    public static boolean isToken(String name) {
        for (HumanAuthor author : values()) {
            if (author.token.equals(name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether an arbiter wrote {@code decision}: its author is present and is no human author's
     * token.
     *
     * @param decision the recorded decision; never null
     * @return {@code true} for an arbiter's decision; {@code false} for a human's, and for a record
     *     with no author
     */
    public static boolean arbiterWrote(Decision decision) {
        @Nullable String author = decision.author();
        return author != null && !isToken(author);
    }
}
