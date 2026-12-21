package com.github.oinsio.gnomish.app.port.run;

import org.jspecify.annotations.Nullable;

/**
 * Which boxes an operator's listing or removal acts on (design D21 of model-task-run-aggregate):
 * exactly one of a task, a project or the whole host. {@link #of} is its one factory, and it refuses
 * an empty scope and two scopes that do not narrow each other, so neither can reach the inventory.
 * A task may be narrowed by its project; that is one scope, not two.
 *
 * <p>Implements FR19 of model-task-run-aggregate.
 */
public sealed interface BoxScope permits BoxScope.OneTask, BoxScope.WholeProject, BoxScope.WholeHost {

    /**
     * The one scope the operator's options name.
     *
     * @param task the task key of {@code --task}, or null when none is given
     * @param project the project identity of {@code --project}, or null when none is given
     * @param all whether {@code --all} is given
     * @return the scope; never null
     * @throws IllegalArgumentException when no scope is given, when {@code --all} is given with a task
     *     or a project, or when a given value is blank
     */
    static BoxScope of(@Nullable String task, @Nullable String project, boolean all) {
        if (all) {
            if (task != null || project != null) {
                throw new IllegalArgumentException("--all cannot be given with --task or --project");
            }
            return WholeHost.INSTANCE;
        }
        if (task != null) {
            return new OneTask(
                    requireValue(task, "--task"), project == null ? null : requireValue(project, "--project"));
        }
        if (project != null) {
            return new WholeProject(requireValue(project, "--project"));
        }
        throw new IllegalArgumentException("a scope is required: --task, --project or --all");
    }

    private static String requireValue(String value, String option) {
        if (value.isBlank()) {
            throw new IllegalArgumentException(option + " needs a value");
        }
        return value;
    }

    /**
     * Whether a box of {@code taskKey} under {@code projectId} is in this scope.
     *
     * @param taskKey the box's task key; never null
     * @param projectId the box's project identity; never null
     */
    boolean covers(String taskKey, String projectId);

    /**
     * Whether an object the inventory cannot group into a box is in this scope, by the project
     * identity and the task key its labels carry (design D21 of model-task-run-aggregate, as amended
     * by the review of task 13.2): a helper or a probe a killed process left goes with its own stamp.
     * A task or a project covers the object only when its labels place it there; an object whose
     * labels carry no project identity goes only with the whole host.
     *
     * @param taskKey the task key the object's labels carry, or null when they carry none
     * @param projectId the project identity the object's labels carry, or null when they carry none
     */
    boolean coversObject(@Nullable String taskKey, @Nullable String projectId);

    /** The boxes of one task key, of the one project given or of any project. */
    final class OneTask implements BoxScope {

        private final String task;
        private final @Nullable String project;

        private OneTask(String task, @Nullable String project) {
            this.task = task;
            this.project = project;
        }

        /** The task key. */
        public String task() {
            return task;
        }

        /** The project identity the task is narrowed to, or null for any project. */
        public @Nullable String project() {
            return project;
        }

        @Override
        public boolean covers(String taskKey, String projectId) {
            return task.equals(taskKey) && (project == null || project.equals(projectId));
        }

        @Override
        public boolean coversObject(@Nullable String taskKey, @Nullable String projectId) {
            return taskKey != null && projectId != null && covers(taskKey, projectId);
        }
    }

    /** Every box of one project identity. */
    final class WholeProject implements BoxScope {

        private final String project;

        private WholeProject(String project) {
            this.project = project;
        }

        /** The project identity. */
        public String project() {
            return project;
        }

        @Override
        public boolean covers(String taskKey, String projectId) {
            return project.equals(projectId);
        }

        @Override
        public boolean coversObject(@Nullable String taskKey, @Nullable String projectId) {
            return project.equals(projectId);
        }
    }

    /** Every box on the host, and every object the inventory could not group into a box. */
    final class WholeHost implements BoxScope {

        private static final WholeHost INSTANCE = new WholeHost();

        private WholeHost() {}

        @Override
        public boolean covers(String taskKey, String projectId) {
            return true;
        }

        @Override
        public boolean coversObject(@Nullable String taskKey, @Nullable String projectId) {
            return true;
        }
    }
}
