package com.github.oinsio.gnomish.sandbox.environment;

import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The one parse of a Docker object's name into the box it belongs to (design D21 of
 * model-task-run-aggregate, as amended by the review of task 13.2): the name is one of the four
 * prefixes of a box's objects, the environment key and a minted suffix. The finder of existing boxes
 * ({@link KeptBoxes#find}), the grouping of the host's objects ({@link BoxGrouping}) and the read of a
 * swept guard ({@link SweptGuardRead}) read a
 * name through it, so the list of prefixes and the match are held once.
 *
 * <p>Implements FR18, FR21 of model-task-run-aggregate.
 *
 * @param box the box the object belongs to; never null
 * @param prefix the prefix of the object's kind in that box: one of {@link #PREFIXES}; never null
 */
record BoxObjectName(BoxName box, String prefix) {

    /** The prefixes of the four objects of a box: its container, guard, volume and network. */
    static final List<String> PREFIXES = List.of(
            FactoryDockerLabels.CONTAINER_PREFIX,
            FactoryDockerLabels.GUARD_PREFIX,
            FactoryDockerLabels.VOLUME_PREFIX,
            FactoryDockerLabels.NETWORK_PREFIX);

    /**
     * The box whose object {@code objectName} is under the environment key {@code environmentKey}.
     *
     * @param objectName the object's own name, as the runtime listed it; never null
     * @param environmentKey the key the object's task label carries, or null when it carries none
     * @return the box and the object's prefix; empty when the name is no object of a box of that key
     */
    static Optional<BoxObjectName> parse(String objectName, @Nullable String environmentKey) {
        if (environmentKey == null
                || ObjectRoleClassifier.baseTaskKey(environmentKey).isBlank()) {
            return Optional.empty();
        }
        for (String prefix : PREFIXES) {
            String head = prefix + environmentKey + "-";
            if (objectName.startsWith(head)) {
                String suffix = objectName.substring(head.length());
                if (BoxName.SUFFIX.matcher(suffix).matches()) {
                    return Optional.of(new BoxObjectName(BoxName.of(environmentKey, suffix), prefix));
                }
            }
        }
        return Optional.empty();
    }
}
