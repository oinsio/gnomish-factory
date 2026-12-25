package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.app.port.run.BoxCondition;
import com.github.oinsio.gnomish.app.port.run.InventoriedBox;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Reads how a box of the inventory stands and how old it is, by the runtime's own timestamps (design
 * D21 of model-task-run-aggregate), as the aged reaper reads an object ({@link SandboxLifecycleAging}):
 * a running container by how long it has run, a stopped one by how long it has been stopped, a
 * remnant by the creation of its volume, else its network, else its guard.
 *
 * <p>A container whose state cannot be read while the runtime still has it counts as running, so a
 * removal without running boxes included leaves it: no box is removed whose container may run. One
 * the runtime no longer has leaves its box a remnant.
 *
 * <p>Implements FR18, FR19 of model-task-run-aggregate.
 */
final class BoxReading {

    private final SandboxLifecycleObjectReader reader;
    private final SandboxLifecycleActions actions;
    private final InstantSource clock;

    BoxReading(SandboxLifecycleObjectReader reader, SandboxLifecycleActions actions, InstantSource clock) {
        this.reader = reader;
        this.actions = actions;
        this.clock = clock;
    }

    /** What the runtime showed: the condition, and the age or null when no timestamp could be read. */
    private record Reading(BoxCondition condition, @Nullable Duration age) {}

    /** The box as the inventory lists it. */
    InventoriedBox of(GroupedBox box) {
        String container = FactoryDockerLabels.containerName(box.name());
        Reading reading = box.present().contains(container) ? container(container) : null;
        if (reading == null || reading.condition() == BoxCondition.REMNANT) {
            reading = remnant(box);
        }
        return new InventoriedBox(
                box.projectId(),
                box.name().taskKey(),
                box.mode().label(),
                box.name().role().label(),
                reading.condition(),
                box.present(),
                reading.age());
    }

    /** An object no box holds, listed alone with the stamp fields its labels carry in the label grammar. */
    InventoriedBox of(ListedDockerObject object) {
        Reading reading = object.kind() == ObjectKind.CONTAINER
                ? container(object.name())
                : new Reading(BoxCondition.REMNANT, createdAge(object.kind(), object.name()));
        return new InventoriedBox(
                BoxGrouping.labeledProject(object),
                BoxGrouping.labeledTask(object),
                null,
                InventoriedBox.UNRECOGNIZED,
                reading.condition(),
                List.of(object.name()),
                reading.age());
    }

    /** The condition of the container {@code name} now, read when a removal's turn comes. */
    BoxCondition conditionNow(String container) {
        return container(container).condition();
    }

    private Reading container(String name) {
        Instant now = clock.instant();
        Optional<ObjectTiming> timing = reader.containerTiming(name);
        if (timing.isPresent()) {
            ObjectTiming t = timing.get();
            return t.running()
                    ? new Reading(BoxCondition.RUNNING, SandboxLifecycleAging.runningAge(t, now))
                    : new Reading(BoxCondition.STOPPED, SandboxLifecycleAging.stoppedAge(t, now));
        }
        boolean exists = actions.stillExists(new ListedDockerObject(name, ObjectKind.CONTAINER, Map.of()));
        return new Reading(exists ? BoxCondition.RUNNING : BoxCondition.REMNANT, null);
    }

    private Reading remnant(GroupedBox box) {
        List<String> present = box.present();
        Duration age = null;
        if (present.contains(FactoryDockerLabels.volumeName(box.name()))) {
            age = createdAge(ObjectKind.VOLUME, FactoryDockerLabels.volumeName(box.name()));
        }
        if (age == null && present.contains(FactoryDockerLabels.networkName(box.name()))) {
            age = createdAge(ObjectKind.NETWORK, FactoryDockerLabels.networkName(box.name()));
        }
        if (age == null && present.contains(FactoryDockerLabels.guardName(box.name()))) {
            age = createdAge(ObjectKind.CONTAINER, FactoryDockerLabels.guardName(box.name()));
        }
        return new Reading(BoxCondition.REMNANT, age);
    }

    private @Nullable Duration createdAge(ObjectKind kind, String name) {
        if (kind == ObjectKind.CONTAINER) {
            return reader.containerTiming(name)
                    .map(t -> Duration.between(t.createdAt(), clock.instant()))
                    .orElse(null);
        }
        List<String> argv = kind == ObjectKind.VOLUME
                ? DockerLifecycleCommands.inspectVolumeCreatedAt(name)
                : DockerLifecycleCommands.inspectNetworkCreatedAt(name);
        return reader.createdAt(name, argv)
                .map(created -> Duration.between(created, clock.instant()))
                .orElse(null);
    }
}
