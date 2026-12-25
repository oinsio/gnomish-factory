package com.github.oinsio.gnomish.sandbox.environment;

import com.github.oinsio.gnomish.app.port.run.BoxCondition;
import com.github.oinsio.gnomish.app.port.run.BoxInventory;
import com.github.oinsio.gnomish.app.port.run.BoxRemovalReport;
import com.github.oinsio.gnomish.app.port.run.BoxRemovalReport.Entry;
import com.github.oinsio.gnomish.app.port.run.BoxRemovalReport.Result;
import com.github.oinsio.gnomish.app.port.run.BoxScope;
import com.github.oinsio.gnomish.app.port.run.BoxScopeAmbiguousException;
import com.github.oinsio.gnomish.app.port.run.BoxSelection;
import com.github.oinsio.gnomish.app.port.run.ContainerRuntimeUnavailableException;
import com.github.oinsio.gnomish.app.port.run.InventoriedBox;
import java.time.Duration;
import java.time.InstantSource;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * The container realization of {@link BoxInventory} (design D21 of model-task-run-aggregate): every
 * object of the host that carries the factory's label, of every project, read through the finder of
 * existing boxes ({@link KeptBoxes#survey}) and grouped by its stamp. A listing reads the runtime
 * only. A removal acts on each selected box in the order the runtime listed them, through {@link
 * BoxRemoval}. A task key given with no project whose boxes belong to more than one project is
 * refused before anything is stopped or removed.
 *
 * <p>Implements FR18, FR19, FR20 of model-task-run-aggregate.
 */
public final class DockerBoxInventory implements BoxInventory {

    private final KeptBoxes boxes;
    private final BoxReading reading;
    private final BoxRemoval removal;

    DockerBoxInventory(DockerCli docker, InstantSource clock) {
        ContainerEnvironmentDisposal disposal = new ContainerEnvironmentDisposal(docker);
        SandboxLifecycleActions actions = new SandboxLifecycleActions(docker, disposal);
        this.boxes = new KeptBoxes(docker);
        this.reading = new BoxReading(new SandboxLifecycleObjectReader(docker), actions, clock);
        this.removal = new BoxRemoval(boxes, disposal, new SweptGuardRead(docker), actions, reading);
    }

    /**
     * The production entry point: {@link DockerCli} is not nameable outside this package, so the
     * composition root threads the bound of each {@code docker} command in.
     *
     * @param clock the source of the instant every box's age is measured against; never null
     * @param dockerCommandTimeout the hard bound on each {@code docker} command; never null
     */
    public static BoxInventory create(InstantSource clock, Duration dockerCommandTimeout) {
        return new DockerBoxInventory(new DockerCli(dockerCommandTimeout), clock);
    }

    /** One entry of the survey: a box grouped by its stamp, or an object no box holds. */
    private sealed interface Surveyed {
        InventoriedBox view();
    }

    private record Stamped(GroupedBox box, InventoriedBox view) implements Surveyed {}

    private record Unrecognized(ListedDockerObject object, InventoriedBox view) implements Surveyed {}

    @Override
    public List<InventoriedBox> list(BoxSelection selection) {
        return reached(() -> selected(selection).stream().map(Surveyed::view).toList());
    }

    @Override
    public BoxRemovalReport preview(BoxSelection selection) {
        return reached(() -> new BoxRemovalReport(unambiguous(selection).stream()
                .map(s -> Entry.of(
                        s.view(),
                        s.view().condition() == BoxCondition.RUNNING && !selection.includeRunning()
                                ? Result.SKIPPED_RUNNING
                                : Result.WOULD_REMOVE))
                .toList()));
    }

    @Override
    public BoxRemovalReport remove(BoxSelection selection) {
        return reached(() -> new BoxRemovalReport(unambiguous(selection).stream()
                .map(s -> switch (s) {
                    case Stamped stamped -> removal.remove(stamped.box(), stamped.view(), selection.includeRunning());
                    case Unrecognized odd -> removal.remove(odd.object(), odd.view(), selection.includeRunning());
                })
                .toList()));
    }

    private List<Surveyed> unambiguous(BoxSelection selection) {
        List<Surveyed> selected = selected(selection);
        if (selection.scope() instanceof BoxScope.OneTask task && task.project() == null) {
            List<String> projects = selected.stream()
                    .map(s -> s.view().projectId())
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
            if (projects.size() > 1) {
                throw new BoxScopeAmbiguousException(task.task(), projects);
            }
        }
        return selected;
    }

    private List<Surveyed> selected(BoxSelection selection) {
        BoxScope scope = selection.scope();
        BoxGrouping survey = boxes.survey();
        Stream<Surveyed> stamped = survey.boxes().stream()
                .filter(box -> scope.covers(box.name().taskKey(), box.projectId()))
                .map(box -> new Stamped(box, reading.of(box)));
        Stream<Surveyed> odd = survey.unrecognized().stream()
                .filter(object ->
                        scope.coversObject(BoxGrouping.labeledTask(object), BoxGrouping.labeledProject(object)))
                .map(object -> new Unrecognized(object, reading.of(object)));
        return Stream.concat(stamped, odd)
                .filter(s -> selection.admitsAge(s.view().knownAge()))
                .toList();
    }

    private static <T> T reached(Supplier<T> read) {
        try {
            return read.get();
        } catch (DockerUnavailableException e) {
            throw new ContainerRuntimeUnavailableException(
                    "the container runtime could not be reached to read the factory's boxes", e);
        }
    }
}
