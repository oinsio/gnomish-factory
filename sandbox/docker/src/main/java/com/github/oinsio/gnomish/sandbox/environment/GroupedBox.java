package com.github.oinsio.gnomish.sandbox.environment;

import java.util.List;

/**
 * One box of the host as its objects' stamps group it (design D21 of model-task-run-aggregate): the
 * name its creation minted, read back from its objects, the project identity and the ownership mode
 * of its stamp, and the names of its objects the runtime listed.
 *
 * <p>Implements FR18 of model-task-run-aggregate.
 *
 * @param name the box's name, read back from its task label and the suffix of its object names
 * @param projectId the project identity its stamp carries; label-safe by the grouping's check
 * @param mode the ownership mode its stamp carries
 * @param present the names of the box's objects the runtime listed, in the order container, guard,
 *     volume, network; never empty
 */
record GroupedBox(BoxName name, String projectId, OwnershipMode mode, List<String> present) {}
