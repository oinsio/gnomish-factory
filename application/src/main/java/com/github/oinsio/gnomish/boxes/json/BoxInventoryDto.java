package com.github.oinsio.gnomish.boxes.json;

import java.util.List;

/**
 * The {@code box-inventory} contract, version 1: {@code gnomish boxes --json} (design D21 of
 * model-task-run-aggregate; {@code docs/adr/0016-json-contract-versioning.md}).
 *
 * <p>Implements FR22 of model-task-run-aggregate.
 *
 * @param version the contract's version
 * @param boxes one entry per box the listing selected, in the order the runtime listed them
 */
public record BoxInventoryDto(int version, List<BoxDto> boxes) {}
