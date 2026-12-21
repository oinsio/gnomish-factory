package com.github.oinsio.gnomish.app.port.run;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * What an operator's listing or removal selects (design D21 of model-task-run-aggregate): a scope,
 * the age the scope is narrowed to, and whether boxes with a running container are included. It
 * cannot be built without a scope, so no removal acts on an unnamed set of boxes.
 *
 * <p>A class, not a record: PIT's in-place redefinition of a record's methods is refused by the JVM
 * (hcoles/pitest#1285), which would take the age rule out of the mutation gate.
 *
 * <p>Implements FR18, FR19 of model-task-run-aggregate.
 */
public final class BoxSelection {

    private final BoxScope scope;
    private final @Nullable Duration olderThan;
    private final boolean includeRunning;

    /**
     * @param scope the one scope; never null
     * @param olderThan only boxes older than this are selected, or null for any age
     * @param includeRunning whether a removal stops and removes a box whose container is running
     */
    public BoxSelection(BoxScope scope, @Nullable Duration olderThan, boolean includeRunning) {
        this.scope = Objects.requireNonNull(scope, "a selection needs a scope");
        if (olderThan != null && olderThan.isNegative()) {
            throw new IllegalArgumentException("an age cannot be negative: " + olderThan);
        }
        this.olderThan = olderThan;
        this.includeRunning = includeRunning;
    }

    /** The selection of {@code scope}, of any age, running boxes left out. */
    public static BoxSelection of(BoxScope scope) {
        return new BoxSelection(scope, null, false);
    }

    /** The one scope. */
    public BoxScope scope() {
        return scope;
    }

    /** The age the scope is narrowed to, or null for any age. */
    public @Nullable Duration olderThan() {
        return olderThan;
    }

    /** Whether a removal stops and removes a box whose container is running. */
    public boolean includeRunning() {
        return includeRunning;
    }

    /**
     * Whether a box of {@code age} passes the age this selection is narrowed to. A box whose age
     * could not be read passes no narrowing: it is not known to be older.
     *
     * @param age the box's age, or empty when it could not be read
     */
    public boolean admitsAge(Optional<Duration> age) {
        return olderThan == null || age.map(a -> a.compareTo(olderThan) > 0).orElse(false);
    }
}
