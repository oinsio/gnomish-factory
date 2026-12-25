package com.github.oinsio.gnomish.boxes.json;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * One box of the two box contracts, with the fields the listing shows (design D21 of
 * model-task-run-aggregate).
 *
 * <p>Implements FR18, FR22 of model-task-run-aggregate.
 *
 * @param projectId the project identity of its stamp; null for an unrecognized entry that carries none
 * @param taskKey the task key of its stamp; null for an unrecognized entry that carries none
 * @param mode the ownership mode ({@code tracked}, {@code manual}); null for an unrecognized entry
 * @param role the role ({@code main}, {@code judge}, {@code verification}) or {@code unrecognized}
 * @param recognized whether it is a box grouped by its stamp, not an object listed alone
 * @param condition the condition's word ({@link BoxWords})
 * @param objects the names of the objects that exist, in the order container, guard, volume, network
 * @param ageSeconds its age in whole seconds by the runtime's timestamps; null when they could not be read
 */
public record BoxDto(
        @Nullable String projectId,
        @Nullable String taskKey,
        @Nullable String mode,
        String role,
        boolean recognized,
        String condition,
        List<String> objects,
        @Nullable Long ageSeconds) {}
