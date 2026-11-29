package com.github.oinsio.gnomish.sandbox.environment;

import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The name of one environment's box (design D12 of harden-verification-integrity): built with the
 * task key and the box's role, empty until the environment's {@code materialize} mints the name
 * of the box it creates, and read afterwards by everything that addresses the box — the exec
 * launches, the egress guard and its denial reads, the self-check, the keep of a rejected box and
 * the disposal. One cell per environment, built by {@link ContainerEnvironmentBuilder} and handed
 * to each of them, because the guard and the self-check are built beside the environment, before
 * any box exists; the name itself is a value only the creation decides.
 *
 * <p>Written only by {@link ContainerTaskExecutionEnvironment#materialize}. Volatile: the readers
 * run on whatever thread drives the box, after the materialize that wrote it.
 *
 * <p>Implements FR9 of harden-verification-integrity.
 */
final class BoxNameCell {

    private final String taskKey;
    private final ObjectRole role;
    private volatile @Nullable BoxName name;

    /**
     * @param taskKey the sanitized task key; never blank
     * @param role the role of the box: main box, judge or verification
     * @throws IllegalArgumentException when {@code role} is not the role of a box
     */
    BoxNameCell(String taskKey, ObjectRole role) {
        BoxName.environmentKey(taskKey, role);
        this.taskKey = taskKey;
        this.role = role;
    }

    /** The task key of this box. */
    String taskKey() {
        return taskKey;
    }

    /** The role of this box: main box, judge or verification. */
    ObjectRole role() {
        return role;
    }

    /** The environment key of this box — its task label's value, and what its log lines name. */
    String environmentKey() {
        return BoxName.environmentKey(taskKey, role);
    }

    /**
     * Mints the name of the box being created, with a suffix drawn once from {@code suffixes}.
     *
     * @return the minted name, from now on what {@link #name()} answers; never null
     */
    BoxName mint(BoxSuffixes suffixes) {
        BoxName minted = new BoxName(taskKey, role, suffixes.next());
        name = minted;
        return minted;
    }

    /**
     * Takes the name of a box of this task and role that already exists — the reattach bridge of
     * task 2.1, removed with the reattach by task 2.3 (design D12).
     */
    void adopt(BoxName existing) {
        if (!existing.taskKey().equals(taskKey) || existing.role() != role) {
            throw new IllegalArgumentException("box " + existing.stem() + " is not a box of " + environmentKey());
        }
        name = existing;
    }

    /**
     * @return the name of this environment's box
     * @throws IllegalStateException before the environment was materialized
     */
    BoxName name() {
        BoxName current = name;
        if (current == null) {
            throw new IllegalStateException("environment not materialized: key " + environmentKey());
        }
        return current;
    }

    /** The name of this environment's box, or empty when no materialize got as far as naming one. */
    Optional<BoxName> named() {
        return Optional.ofNullable(name);
    }
}
