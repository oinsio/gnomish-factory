package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * The final {@link TaskContext} a spec hands a {@link TaskOutcome} it builds by hand when the
 * subject under test never reads the outcome's context (D15 of add-decision-arbiter): a recorder
 * that writes the outcome's kind, a mapper over its state. A spec whose subject reads the context
 * — a finish report, a checkpoint, a console render — builds the outcome over the context it
 * asserts on instead.
 *
 * <p>FR8, FR9 of add-decision-arbiter: every outcome variant carries its run's final context.
 */
final class FinalContextFixture {

    /** A task context with no decisions, for outcomes whose context the subject never reads. */
    static final TaskContext ANY =
    new TaskContext('TASK-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])

    private FinalContextFixture() {}
}
