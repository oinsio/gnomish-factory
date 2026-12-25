package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.app.port.run.BoxCondition;
import com.github.oinsio.gnomish.app.port.run.BoxRemovalReport.Entry;
import com.github.oinsio.gnomish.app.port.run.BoxRemovalReport.Result;
import com.github.oinsio.gnomish.app.port.run.InventoriedBox;
import java.util.List;

/**
 * The operator's removal of one box of the inventory (design D21 of model-task-run-aggregate): the
 * box's condition is read again when its turn comes; a running box is left unless running boxes are
 * included, and is otherwise stopped first through {@link KeptBox#stop}, the box found again by its
 * stamp; its guard is read through {@link SweptGuardRead}; and the box is removed through the one
 * owner of whether a box is gone, {@link ContainerEnvironmentDisposal}, whose answer becomes the
 * entry. An unrecognized object goes by its own name, as the sweep removes it.
 *
 * <p>Implements FR19, FR20, FR21 of model-task-run-aggregate.
 */
final class BoxRemoval {

    private final KeptBoxes boxes;
    private final ContainerEnvironmentDisposal disposal;
    private final SweptGuardRead guards;
    private final SandboxLifecycleActions actions;
    private final BoxReading reading;

    BoxRemoval(
            KeptBoxes boxes,
            ContainerEnvironmentDisposal disposal,
            SweptGuardRead guards,
            SandboxLifecycleActions actions,
            BoxReading reading) {
        this.boxes = boxes;
        this.disposal = disposal;
        this.guards = guards;
        this.actions = actions;
        this.reading = reading;
    }

    /** Removes the box {@code box}, which the inventory listed as {@code view}. */
    Entry remove(GroupedBox box, InventoriedBox view, boolean includeRunning) {
        BoxName name = box.name();
        if (reading.conditionNow(FactoryDockerLabels.containerName(name)) == BoxCondition.RUNNING) {
            if (!includeRunning) {
                return Entry.of(view, Result.SKIPPED_RUNNING);
            }
            boolean stopped = boxes.find(new StampSelector(name.environmentKey(), box.projectId())).stream()
                    .filter(kept -> kept.name().equals(name))
                    .findFirst()
                    .map(KeptBox::stop)
                    .orElse(false);
            if (!stopped) {
                return answer(view, boxes.remaining(name));
            }
        }
        guards.beforeOperatorRemoval(name);
        return disposal.dispose(name) instanceof Disposal.Left left
                ? new Entry(view, Result.LEFT, left.objects())
                : Entry.of(view, Result.REMOVED);
    }

    /** Removes an object no box holds by its own name, in a scope its labels place it in or the whole host. */
    Entry remove(ListedDockerObject object, InventoriedBox view, boolean includeRunning) {
        if (object.kind() == ObjectKind.CONTAINER && reading.conditionNow(object.name()) == BoxCondition.RUNNING) {
            if (!includeRunning) {
                return Entry.of(view, Result.SKIPPED_RUNNING);
            }
            if (!actions.stop(object)) {
                return answer(view, stillThere(object));
            }
        }
        actions.removeByOwnName(object);
        return answer(view, stillThere(object));
    }

    private List<String> stillThere(ListedDockerObject object) {
        return actions.stillExists(object) ? List.of(object.name()) : List.of();
    }

    private static Entry answer(InventoriedBox view, List<String> left) {
        return left.isEmpty() ? Entry.of(view, Result.REMOVED) : new Entry(view, Result.LEFT, left);
    }
}
