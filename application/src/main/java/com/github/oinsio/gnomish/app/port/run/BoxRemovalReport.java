package com.github.oinsio.gnomish.app.port.run;

import java.util.List;
import java.util.Objects;

/**
 * What an operator's removal, or its dry run, did to each box of its selection (design D21 of
 * model-task-run-aggregate): one entry per box, with a {@link Result} the inventory chose, so no
 * caller words a removal's outcome itself. A report with no entry is a selection that matched no
 * box.
 *
 * <p>Implements FR19, FR21 of model-task-run-aggregate.
 *
 * @param entries one entry per box of the selection, in the order the runtime listed them; never null
 */
public record BoxRemovalReport(List<Entry> entries) {

    public BoxRemovalReport {
        entries = List.copyOf(entries);
    }

    /** What became of one box. */
    public enum Result {
        /** The box was removed: the runtime lists none of its objects. */
        REMOVED,
        /** A dry run: the same call without it would remove the box. */
        WOULD_REMOVE,
        /** The box's container runs, and running boxes were not included. */
        SKIPPED_RUNNING,
        /** The removal left some of the box's objects in place. */
        LEFT
    }

    /**
     * One box and what became of it.
     *
     * @param box the box as the inventory listed it; never null
     * @param result what became of it; never null
     * @param left the objects still there: non-empty exactly when the result is {@link Result#LEFT}
     */
    public record Entry(InventoriedBox box, Result result, List<String> left) {

        public Entry {
            Objects.requireNonNull(box, "box");
            Objects.requireNonNull(result, "result");
            left = List.copyOf(left);
            if ((result == Result.LEFT) == left.isEmpty()) {
                throw new IllegalArgumentException("the objects left are named exactly for a box that left some");
            }
        }

        /** An entry with nothing left: removed, would be removed, or skipped. */
        public static Entry of(InventoriedBox box, Result result) {
            return new Entry(box, result, List.of());
        }
    }

    /** Whether some box of the selection left an object. */
    public boolean anyLeft() {
        return entries.stream().anyMatch(e -> e.result() == Result.LEFT);
    }
}
