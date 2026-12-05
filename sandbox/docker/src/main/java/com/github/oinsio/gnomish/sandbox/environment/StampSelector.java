package com.github.oinsio.gnomish.sandbox.environment;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Which existing boxes a reach asks for, by the labels their stamps carry (design D12, D14 of
 * harden-verification-integrity): the environment key the task label of every object of a box
 * holds, and optionally the project. It is the only way {@link KeptBoxes#find} finds a box — a
 * listing filtered by labels a creation stamped — so no caller computes the name of a box that
 * exists.
 *
 * <p>Three forms: one with no project for the sweep's disposal, which holds a key and nothing
 * else; {@link RunOwnership#boxesOf}, every box of a run's task key in its project; and {@link
 * RunOwnership#boxesBefore}, the same boxes except those the present tenure created (design D20):
 * docker cannot negate a label filter, so the exception is a second selector — the present
 * tenure's instance and epoch labels beside the key's — whose objects {@link KeptBoxes#find} lists
 * and subtracts.
 *
 * <p>A class, not a record: PIT's in-place redefinition of a record's methods is refused by the JVM
 * (hcoles/pitest#1285), which would take the one decision here out of the mutation gate.
 *
 * <p>Implements FR9, FR11 of harden-verification-integrity.
 */
final class StampSelector {

    private final String environmentKey;
    private final @Nullable String projectId;
    private final List<String> tenureLabels;
    private final @Nullable StampSelector excluded;

    /**
     * @param environmentKey the task label's value: the key of the boxes asked for; never blank
     * @param projectId the project label's value, or null for any project
     */
    StampSelector(String environmentKey, @Nullable String projectId) {
        this(environmentKey, projectId, List.of(), null);
    }

    private StampSelector(
            String environmentKey,
            @Nullable String projectId,
            List<String> tenureLabels,
            @Nullable StampSelector excluded) {
        if (environmentKey.isBlank()) {
            throw new IllegalArgumentException("a stamp selector needs an environment key");
        }
        this.environmentKey = environmentKey;
        this.projectId = projectId;
        this.tenureLabels = List.copyOf(tenureLabels);
        this.excluded = excluded;
    }

    /**
     * This selector without the objects whose labels also carry every {@code key=value} of {@code
     * tenure} — the present tenure's instance and, for a {@code tracked} run, its epoch.
     *
     * @param tenure the {@code key=value} label assignments naming the tenure to leave out; never empty
     */
    StampSelector except(List<String> tenure) {
        if (tenure.isEmpty()) {
            throw new IllegalArgumentException("an excepted tenure needs at least one label");
        }
        return new StampSelector(
                environmentKey, projectId, List.of(), new StampSelector(environmentKey, projectId, tenure, null));
    }

    /** The selector of the objects to leave out of this one's listing, when it names a tenure. */
    Optional<StampSelector> excluded() {
        return Optional.ofNullable(excluded);
    }

    /** The task label's value: the key of the boxes asked for. */
    String environmentKey() {
        return environmentKey;
    }

    /** The project label's value, or null for any project. */
    @Nullable
    String projectId() {
        return projectId;
    }

    /**
     * The {@code --filter} pairs of a listing: the factory label, the task label, the project
     * label where the selector names one, and a tenure's labels where it is the excepted one. Docker ANDs repeated label filters and matches a {@code
     * label=k=v} filter exactly, so the key {@code <task>} never selects the objects of {@code
     * <task>-j}.
     */
    List<String> filterArgs() {
        List<String> argv = new ArrayList<>(List.of(
                "--filter",
                FactoryDockerLabels.factoryLabelFilter(),
                "--filter",
                "label=" + FactoryDockerLabels.taskLabelAssignment(environmentKey)));
        if (projectId != null) {
            argv.addAll(List.of("--filter", FactoryDockerLabels.projectLabelFilter(projectId)));
        }
        for (String label : tenureLabels) {
            argv.addAll(List.of("--filter", "label=" + label));
        }
        return List.copyOf(argv);
    }
}
