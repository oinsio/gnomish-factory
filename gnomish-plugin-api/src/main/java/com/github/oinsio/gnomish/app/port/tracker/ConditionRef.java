package com.github.oinsio.gnomish.app.port.tracker;

/**
 * A condition task's canonical identity: an opaque string the adapter mints and reads back, as
 * {@link TaskRef} is for a task (design D5 of add-subscription-limit-gate). A type of its own, so
 * no task operation can be handed a condition task by its signature: a condition task is never a
 * task (FR15), and an adapter that meets a condition task's identity spelled as a {@link TaskRef}
 * reports it as gone.
 *
 * <p>Inert value data compared by content; a blank id is rejected because a condition task with no
 * identity cannot be updated, closed or handed to a human.
 *
 * <p>Implements FR15, FR16 of add-subscription-limit-gate.
 *
 * @param id the canonical, adapter-minted identity of the condition task; never blank
 */
public record ConditionRef(String id) {

    public ConditionRef {
        id = requireNonBlank(id);
    }

    /**
     * Fails fast on a blank {@code id}. Kept as an explicit static method rather than inline in the
     * compact constructor: PIT's record filter suppresses all mutations inside a record's canonical
     * constructor, which would silently exempt this validation from the 100% mutation gate.
     */
    private static String requireNonBlank(String value) {
        if (value.isBlank()) {
            throw new IllegalArgumentException("ConditionRef.id must not be blank");
        }
        return value;
    }
}
