package com.github.oinsio.gnomish.status.json;

import java.util.List;

/**
 * The JSON contract's {@code currentStage} section: {@code visit}, {@code attemptsUsed}
 * and {@code attempts} (spec.md). The whole section is {@code null} at
 * {@code pipelineEnd}, where the attempt history has been reset by advancement.
 *
 * <p>Implements FR11, M3 of add-manual-run; FR6 of make-run-headless; FR16 of
 * add-signal-transitions.
 *
 * @param visit the current visit: its number and what opened it (additive under v1)
 * @param attemptsUsed quality failures burned in the current stage
 * @param attempts every executed round of the current stage, in order
 */
public record CurrentStageDto(VisitDto visit, int attemptsUsed, List<AttemptDto> attempts) {}
