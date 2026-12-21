package com.github.oinsio.gnomish.app.port.run;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * One box of the {@link BoxInventory}, as the container runtime shows it (design D21 of
 * model-task-run-aggregate): what its stamp says (the project identity, the task key, the ownership
 * mode and the role), its {@link BoxCondition}, the objects of it that exist, and its age by the
 * runtime's own timestamps. A box is never named by a string a caller composed: the inventory builds
 * it from what the runtime lists.
 *
 * <p>An object that carries the factory's ownership label and no full stamp, or whose name is no
 * object of a box, is listed alone, as an unrecognized entry: {@link #recognized()} is false, its
 * stamp fields are what its labels carry or null, and its one object is itself.
 *
 * <p>A class, not a record: PIT's in-place redefinition of a record's methods is refused by the JVM
 * (hcoles/pitest#1285), which would take its one decision out of the mutation gate.
 *
 * <p>Implements FR18 of model-task-run-aggregate.
 */
public final class InventoriedBox {

    /** The role word of an entry the inventory could not group into a box. */
    public static final String UNRECOGNIZED = "unrecognized";

    private final @Nullable String projectId;
    private final @Nullable String taskKey;
    private final @Nullable String mode;
    private final String role;
    private final BoxCondition condition;
    private final List<String> objects;
    private final @Nullable Duration age;

    /**
     * @param projectId the project identity of the stamp; null only for an unrecognized entry
     * @param taskKey the task key of the stamp; null only for an unrecognized entry whose labels
     *     carry none
     * @param mode the ownership mode's word ({@code tracked}, {@code manual}); null only for an
     *     unrecognized entry
     * @param role the role's word ({@code main}, {@code judge}, {@code verification}), or {@link
     *     #UNRECOGNIZED} for an unrecognized entry; never null
     * @param condition the condition the runtime showed; never null
     * @param objects the names of the objects that exist, in the order container, guard, volume,
     *     network; never empty
     * @param age how old the box is by the runtime's timestamps, or null when they could not be read
     */
    public InventoriedBox(
            @Nullable String projectId,
            @Nullable String taskKey,
            @Nullable String mode,
            String role,
            BoxCondition condition,
            List<String> objects,
            @Nullable Duration age) {
        this.role = Objects.requireNonNull(role, "role");
        this.condition = Objects.requireNonNull(condition, "condition");
        this.objects = List.copyOf(objects);
        if (this.objects.isEmpty()) {
            throw new IllegalArgumentException("a box of the inventory has at least one object");
        }
        if (!UNRECOGNIZED.equals(role) && (projectId == null || taskKey == null || mode == null)) {
            throw new IllegalArgumentException("a recognized box carries its project, task and mode");
        }
        this.projectId = projectId;
        this.taskKey = taskKey;
        this.mode = mode;
        this.age = age;
    }

    /** The project identity of the stamp; null only for an unrecognized entry. */
    public @Nullable String projectId() {
        return projectId;
    }

    /** The task key of the stamp; null only for an unrecognized entry whose labels carry none. */
    public @Nullable String taskKey() {
        return taskKey;
    }

    /** The ownership mode's word; null only for an unrecognized entry. */
    public @Nullable String mode() {
        return mode;
    }

    /** The role's word, or {@link #UNRECOGNIZED}. */
    public String role() {
        return role;
    }

    /** The condition the runtime showed. */
    public BoxCondition condition() {
        return condition;
    }

    /** The names of the objects that exist, in the order container, guard, volume, network. */
    public List<String> objects() {
        return objects;
    }

    /** How old the box is, or null when the runtime's timestamps could not be read. */
    public @Nullable Duration age() {
        return age;
    }

    /** Whether the entry is a box grouped by its stamp, not an unrecognized object. */
    public boolean recognized() {
        return !UNRECOGNIZED.equals(role);
    }

    /** The box's age, or empty when the runtime's timestamps could not be read. */
    public Optional<Duration> knownAge() {
        return Optional.ofNullable(age);
    }
}
