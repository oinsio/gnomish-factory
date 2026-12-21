package com.github.oinsio.gnomish.app.port.run;

import java.util.List;

/**
 * What the factory left on a host, and the operator's removal of it (design D21 of
 * model-task-run-aggregate): every Docker object that carries the factory's ownership label, of
 * every project, grouped into boxes by their stamp. It needs no project directory and reads no task
 * branch and no tracker. Every method takes a {@link BoxSelection}, never an object name, a kind or
 * a raw key, so a removal is always of whole boxes of one scope.
 *
 * <p>A removal reads each box's condition again when its turn comes, skips a running box unless
 * running boxes are included (and stops its container first when they are), reads its guard before
 * the guard is removed, and answers what each removal left.
 *
 * <p>Implements FR18, FR19, FR20 of model-task-run-aggregate.
 */
public interface BoxInventory {

    /**
     * The boxes the selection names; changes nothing in the runtime.
     *
     * @throws ContainerRuntimeUnavailableException when the runtime cannot be reached or refuses a listing
     */
    List<InventoriedBox> list(BoxSelection selection);

    /**
     * What {@link #remove} would do with the same selection, with nothing stopped or removed.
     *
     * @throws BoxScopeAmbiguousException when a task key with no project names boxes of two projects
     * @throws ContainerRuntimeUnavailableException when the runtime cannot be reached or refuses a listing
     */
    BoxRemovalReport preview(BoxSelection selection);

    /**
     * Removes the whole boxes the selection names, one at a time.
     *
     * @throws BoxScopeAmbiguousException when a task key with no project names boxes of two projects;
     *     nothing is removed then
     * @throws ContainerRuntimeUnavailableException when the runtime cannot be reached or refuses a listing
     */
    BoxRemovalReport remove(BoxSelection selection);
}
