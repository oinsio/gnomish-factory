package com.github.oinsio.gnomish.status;

import java.util.Optional;

/**
 * Decides whether a status report names the law it was read against (design D21 of
 * add-signal-transitions). The limits of the transitions and the stage an approval leads to are the
 * only values a report takes from the law, so the reading is shown exactly when the report shows
 * transitions or a pending signal. The text and the JSON document both ask here.
 *
 * <p>Kept outside {@link StatusStanding}, whose record methods PIT cannot redefine
 * (hcoles/pitest#1285).
 *
 * <p>Implements FR16, UX4 of add-signal-transitions.
 */
public final class LawSection {

    private LawSection() {}

    /**
     * The reading a render shows for {@code standing}.
     *
     * @param standing the standing the report shows; never null
     * @return the reading, or empty when no value of the report was read from the law
     */
    public static Optional<StatusLawReading> of(StatusStanding standing) {
        return standing.anyTransition() || standing.gate().isPresent() ? Optional.of(standing.law()) : Optional.empty();
    }
}
