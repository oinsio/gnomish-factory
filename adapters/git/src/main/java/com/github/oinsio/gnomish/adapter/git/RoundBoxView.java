package com.github.oinsio.gnomish.adapter.git;

import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment;
import java.util.Optional;

/**
 * The round box as a collaborator that acts on the round in flight sees it (design D11, D19 of
 * harden-verification-integrity): the box the run's {@link RoundBox} records now, if any. The
 * sandboxed persistence reads the denial position from it when one is recorded, and lands a round's
 * own pending commit through it while it runs; a resume of an interrupted verification records no
 * round box at all, and its round's record is still written — from objects in the factory clone.
 *
 * <p>A role interface rather than the {@link RoundBox} itself, so a spec hands a persistence a fixed
 * environment without building a live box.
 *
 * <p>Implements FR8 of harden-verification-integrity.
 */
@FunctionalInterface
public interface RoundBoxView {

    /** The recorded round box; empty before the first one, and on a resume that created none. */
    Optional<TaskExecutionEnvironment> current();

    /**
     * The recorded round box, for a write that only a running round makes.
     *
     * @throws IllegalStateException if no round box is recorded
     */
    default TaskExecutionEnvironment requireCurrent() {
        return current().orElseThrow(() -> new IllegalStateException("no round box yet: no round has opened"));
    }
}
