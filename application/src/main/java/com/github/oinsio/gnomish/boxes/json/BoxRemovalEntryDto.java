package com.github.oinsio.gnomish.boxes.json;

import java.util.List;

/**
 * One box of the {@code box-removal} contract and what became of it (design D21 of
 * model-task-run-aggregate).
 *
 * <p>Implements FR22 of model-task-run-aggregate.
 *
 * @param box the box as the inventory listed it
 * @param result the result's word ({@link BoxWords}): {@code removed}, {@code wouldRemove}, {@code
 *     skippedRunning} or {@code left}
 * @param left the objects still there; non-empty exactly for {@code left}
 */
public record BoxRemovalEntryDto(BoxDto box, String result, List<String> left) {}
