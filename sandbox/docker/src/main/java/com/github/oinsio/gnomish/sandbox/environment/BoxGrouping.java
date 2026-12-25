package com.github.oinsio.gnomish.sandbox.environment;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Every object of the host that carries the factory's label, grouped into boxes by its stamp (design
 * D21 of model-task-run-aggregate): an object belongs to a box when its labels carry a task key, a
 * project identity and a role this build reads, and its name is the name of an object of a box of
 * that key (a box, guard, volume or network prefix, the key and a minted suffix). Every other object
 * is unrecognized: it has no full stamp, or it is no object of a box (a helper a killed process
 * left). It is removed by its own name, by a scope its labels place it in, or by the whole host
 * when they carry no project identity.
 *
 * <p>A class, not a record: PIT's in-place redefinition of a record's methods is refused by the JVM
 * (hcoles/pitest#1285), which would take the grouping out of the mutation gate.
 *
 * <p>Implements FR18 of model-task-run-aggregate.
 */
final class BoxGrouping {

    /**
     * The grammar of a project identity the factory stamps ({@code ProjectIdentity}): a label value
     * outside it was not written by a factory, so its object has no full stamp.
     */
    private static final Pattern LABEL_SAFE = Pattern.compile("[A-Za-z0-9._-]+");

    private final List<GroupedBox> boxes;
    private final List<ListedDockerObject> unrecognized;

    private BoxGrouping(List<GroupedBox> boxes, List<ListedDockerObject> unrecognized) {
        this.boxes = boxes;
        this.unrecognized = unrecognized;
    }

    /** The boxes, in the order their first object was listed. */
    List<GroupedBox> boxes() {
        return boxes;
    }

    /** The objects no box holds, in the order they were listed. */
    List<ListedDockerObject> unrecognized() {
        return unrecognized;
    }

    /** Groups the listed objects of the three kinds. */
    static BoxGrouping of(List<ListedDockerObject> objects) {
        Map<BoxName, GroupedBox> boxes = new LinkedHashMap<>();
        Map<BoxName, Set<String>> present = new LinkedHashMap<>();
        List<ListedDockerObject> unrecognized = new ArrayList<>();
        for (ListedDockerObject object : objects) {
            Map<String, String> labels = object.labels();
            String project = labels.get(FactoryDockerLabels.PROJECT_LABEL);
            BoxName name = BoxObjectName.parse(object.name(), labels.get(FactoryDockerLabels.TASK_LABEL))
                    .map(BoxObjectName::box)
                    .orElse(null);
            if (name == null
                    || project == null
                    || !labelSafe(project)
                    || ObjectRoleClassifier.classify(labels) == ObjectRole.UNRECOGNIZED) {
                unrecognized.add(object);
                continue;
            }
            boxes.putIfAbsent(
                    name, new GroupedBox(name, project, ObjectOwnershipClassifier.classify(labels), List.of()));
            present.computeIfAbsent(name, n -> new LinkedHashSet<>()).add(object.name());
        }
        List<GroupedBox> grouped = boxes.values().stream()
                .map(box -> new GroupedBox(
                        box.name(),
                        box.projectId(),
                        box.mode(),
                        inOrder(box.name(), present.getOrDefault(box.name(), Set.of()))))
                .toList();
        return new BoxGrouping(grouped, List.copyOf(unrecognized));
    }

    /**
     * The project identity an object's labels carry in the label grammar, or null: what a scope
     * places an object outside a box by (design D21 of model-task-run-aggregate).
     */
    static @Nullable String labeledProject(ListedDockerObject object) {
        String project = object.labels().get(FactoryDockerLabels.PROJECT_LABEL);
        return labelSafe(project) ? project : null;
    }

    /**
     * The task key an object's labels carry in the label grammar, without a judge's or a
     * verification box's ending, or null.
     */
    static @Nullable String labeledTask(ListedDockerObject object) {
        String key = object.labels().get(FactoryDockerLabels.TASK_LABEL);
        return key != null && labelSafe(key) ? ObjectRoleClassifier.baseTaskKey(key) : null;
    }

    /** Whether a label value is of the grammar the factory stamps a project identity or a key in. */
    static boolean labelSafe(@Nullable String value) {
        return value != null && LABEL_SAFE.matcher(value).matches();
    }

    private static List<String> inOrder(BoxName name, Set<String> listed) {
        return List.of(
                        FactoryDockerLabels.containerName(name),
                        FactoryDockerLabels.guardName(name),
                        FactoryDockerLabels.volumeName(name),
                        FactoryDockerLabels.networkName(name))
                .stream()
                .filter(listed::contains)
                .toList();
    }
}
