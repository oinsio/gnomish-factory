package com.github.oinsio.gnomish.app.take;

/**
 * The text of a park as a function of its delivery note (design D16 as amended 2026-12-07 of
 * add-decision-arbiter): the note is known only once the park's fence has run, and it is a part of
 * the publication the comment fit composes, never a line joined to a fitted text afterwards. A
 * caller of {@link GuardedPark#attempt} hands the fit itself, so the park's text is fitted with the
 * note inside the budget.
 *
 * <p>Implements FR8, NFR-R3, D16 of add-decision-arbiter.
 */
@FunctionalInterface
public interface ParkText {

    /**
     * The park's text carrying {@code note} as its last part.
     *
     * @param note the delivery note of the park's fence, or an empty string when there is nothing to
     *     tell the human; never null
     * @return the text the park is written with; never null
     */
    String withNote(String note);
}
