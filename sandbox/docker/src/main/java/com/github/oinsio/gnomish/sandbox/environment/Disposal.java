package com.github.oinsio.gnomish.sandbox.environment;

import java.util.List;

/**
 * What the disposal of one box left (design D22 of model-task-run-aggregate): the box is gone, or
 * some of its objects are still there. {@link ContainerEnvironmentDisposal#dispose(BoxName)} answers
 * it from what the runtime lists for the box after its four removals, never from the exit codes of
 * the removals, so a repeated or a racing disposal of a box that is gone answers {@link Gone}.
 *
 * <p>Each caller reports a {@link Left} once, on its own plane: the environment's own disposal and
 * a kept box's disposal in one coded warning, the sweep as the verdict of a refused removal.
 *
 * <p>Implements FR21, G10 of model-task-run-aggregate.
 */
sealed interface Disposal permits Disposal.Gone, Disposal.Left {

    /** The answer of a disposal after which the runtime lists no object of the box. */
    Disposal GONE = new Gone();

    /** The runtime lists no object of the box: its container, guard, volume and network are gone. */
    record Gone() implements Disposal {}

    /**
     * The runtime still lists some objects of the box, or could not say whether they are gone.
     *
     * @param objects the names of the box's objects that are still there, in the order container,
     *     guard, volume, network; never empty, and minted by the factory, never read from the runtime
     */
    record Left(List<String> objects) implements Disposal {}
}
