package com.github.oinsio.gnomish.app.sandboxlifecycle;

import com.github.oinsio.gnomish.app.port.tracker.OpenTask;
import java.util.List;

/**
 * The one tracker read the ownership verdict makes (design D15 of harden-verification-integrity):
 * the open-task listing, taken by the pass itself at most once and after its object listing —
 * never a listing another loop published. A role interface over the tracker port's {@code
 * listOpen}, so the verdict depends on that read alone.
 *
 * <p>Implements FR12, NFR-C2 of harden-verification-integrity.
 */
@FunctionalInterface
public interface OwnershipListing {

    /**
     * Lists the open tasks with their claim facts.
     *
     * @return the open tasks; never null
     * @throws RuntimeException when the tracker cannot be read — the pass then judges no object that
     *     needs the listing (row 5)
     */
    List<OpenTask> listOpen();
}
