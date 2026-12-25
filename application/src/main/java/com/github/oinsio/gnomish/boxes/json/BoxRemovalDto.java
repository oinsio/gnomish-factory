package com.github.oinsio.gnomish.boxes.json;

import java.util.List;

/**
 * The {@code box-removal} contract, version 1: {@code gnomish boxes rm --json}, a removal or its dry
 * run (design D21 of model-task-run-aggregate; {@code docs/adr/0016-json-contract-versioning.md}).
 *
 * <p>Implements FR22 of model-task-run-aggregate.
 *
 * @param version the contract's version
 * @param dryRun whether the call removed nothing and reports what it would remove
 * @param entries one entry per box in scope, in the order the runtime listed them
 */
public record BoxRemovalDto(int version, boolean dryRun, List<BoxRemovalEntryDto> entries) {}
