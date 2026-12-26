package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.Signal;
import com.github.oinsio.gnomish.domain.pipeline.SignalSource;

/**
 * The signal a passing round of a {@code manual} stage gave, recorded at the stage's gate until the
 * gate is approved (glossary "Pending signal"; design D12 of add-signal-transitions): the approval
 * write follows it, and the approval commit and the decision commit of a reply at the gate remove
 * it. A {@link TaskState} at a gate carries at most one; every other state carries none.
 *
 * <p>Inert data. The findings a signal carries join it with the findings tasks of this change.
 *
 * <p>Implements FR11 of add-signal-transitions.
 *
 * @param signal the signal the gate's passing round gave
 * @param source who gave the signal
 */
public record PendingSignal(Signal signal, SignalSource source) {}
