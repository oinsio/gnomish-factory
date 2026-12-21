package com.github.oinsio.gnomish.app.port.run;

import java.io.Serial;
import java.util.List;

/**
 * A removal of one task key, given no project, whose key boxes of more than one project carry
 * (design D21 of model-task-run-aggregate): the inventory refuses it and removes nothing, and the
 * message names every project identity so the operator can narrow the task by one.
 *
 * <p>Implements FR19 of model-task-run-aggregate.
 */
public final class BoxScopeAmbiguousException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final List<String> projects;

    /**
     * @param task the task key the removal named; never blank
     * @param projects the project identities whose boxes carry it, two or more; never null
     */
    public BoxScopeAmbiguousException(String task, List<String> projects) {
        super("the task " + task + " has boxes of more than one project (" + String.join(", ", projects)
                + "); name one with --project");
        this.projects = List.copyOf(projects);
    }

    /** The project identities whose boxes carry the task key. */
    public List<String> projects() {
        return projects;
    }
}
