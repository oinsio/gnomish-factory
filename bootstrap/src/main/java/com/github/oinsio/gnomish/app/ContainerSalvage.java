package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.adapter.git.EnvironmentSalvage;
import com.github.oinsio.gnomish.adapter.git.RoundBox;
import com.github.oinsio.gnomish.adapter.git.SalvageImport;
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource;
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import com.github.oinsio.gnomish.sandbox.environment.LeasedEnvironment;
import java.util.Optional;

/**
 * The salvage of a container run, for both environments a salvage runs in (design D20, D21 of
 * harden-verification-integrity): the run's own live box, which only the revocation stop reaches,
 * and a salvage helper over a box an earlier tenure kept, which only a resume reaches. Both land
 * through the run's one {@link SalvageImport}: the factory writes the salvage commit from the box's
 * harvested content, stamped with the run's tenure.
 *
 * <p>Implements FR6 of add-sandbox-core; FR15 of add-tracker-port.
 */
final class ContainerSalvage {

    private final RoundBox roundBox;
    private final ClaimEpochSource epochs;
    private final SalvageImport landing;

    ContainerSalvage(RoundBox roundBox, ClaimEpochSource epochs, SalvageImport landing) {
        this.roundBox = roundBox;
        this.epochs = epochs;
        this.landing = landing;
    }

    /**
     * The salvage in the run's own live box, the one this tenure created and still holds — the
     * revocation stop's (FR15 of add-tracker-port), never a resume's. Present only while the round
     * box runs: once it was stopped after its closing harvest it is no box to write into (design
     * D13 as amended 2026-12-02 of harden-verification-integrity).
     */
    Optional<EnvironmentSalvage> live() {
        return roundBox.running().isPresent()
                ? Optional.of(over(new LeasedEnvironment(roundBox::requireCurrent)))
                : Optional.empty();
    }

    /** The salvage in {@code environment}: the live box's lease, or a salvage helper over a kept box. */
    EnvironmentSalvage over(TaskExecutionEnvironment environment) {
        return new EnvironmentSalvage(environment, epochs, landing);
    }
}
