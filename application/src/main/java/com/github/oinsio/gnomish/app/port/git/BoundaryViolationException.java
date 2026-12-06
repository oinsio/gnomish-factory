package com.github.oinsio.gnomish.app.port.git;

import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.io.Serial;

/**
 * A refusal of the gnome range rule: content that would enter the task branch — a range above the
 * factory register, or a box's harvested content — breaks it, and neither the branch nor the
 * register moved. The port-level type of the git adapter's round-boundary violation, so a layer
 * that cannot see the adapter can classify it (design D28 rule 4 of harden-verification-integrity).
 *
 * <p>Where it is raised decides who owns it. Raised inside a round's persistence, the engine turns
 * it into the task's {@code Aborted} outcome (design D26), and it never reaches a caller. Raised
 * outside a round — by a resume's lifecycle commit over a range that failed, or by the resume's
 * salvage over a kept box — it is as deterministic as a branch shape: the next pickup reads the
 * same range or the same kept box. A claimed run therefore parks the task for a human on that
 * first refusal, through the quarantine arm of the claimed run's failure dispatch, with no abort
 * counted; the crash arm would return the task to the pool to meet the same refusal again.
 *
 * <p>Implements FR18, FR23 of harden-verification-integrity.
 */
public abstract class BoundaryViolationException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final transient UntrustedText reason;

    /**
     * @param message the whole sentence, composed by the subclass from {@code reason}'s log exit
     *     (design D5 of type-untrusted-text: a carrier never reaches a throwable whole); never blank
     * @param reason which rule was broken and by what — the commit, the path — as a carrier, since
     *     one arm quotes what git printed; never null
     */
    protected BoundaryViolationException(String message, UntrustedText reason) {
        super(message);
        this.reason = reason;
    }

    /**
     * The violation's own sentence, for the report a human is parked with (NFR-O2): which rule was
     * broken and by what, and, for a range this clone took from origin, that it did not admit it.
     *
     * @return the reason as raised; never null
     */
    public UntrustedText reason() {
        return reason;
    }
}
