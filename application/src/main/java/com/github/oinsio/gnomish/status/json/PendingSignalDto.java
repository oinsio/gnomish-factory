package com.github.oinsio.gnomish.status.json;

/**
 * The JSON contract's top-level {@code pendingSignal}: the signal a gate holds and where its
 * approval leads (design D21 of add-signal-transitions). Additive under contract v1, omitted when
 * the task holds none.
 *
 * <p>Implements FR16, UX4 of add-signal-transitions.
 *
 * @param signal the signal's name
 * @param source who gave the signal
 * @param approvalLeadsTo where an approval leads, or why that is not shown
 */
public record PendingSignalDto(String signal, String source, ApprovalTargetDto approvalLeadsTo) {}
