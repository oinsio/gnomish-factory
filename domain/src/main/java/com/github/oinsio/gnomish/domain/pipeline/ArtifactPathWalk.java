package com.github.oinsio.gnomish.domain.pipeline;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;

/**
 * The path walk over one pipeline, one output id at a time: for an id, the stages a path from
 * the start reaches before any stage producing the id, each with its predecessor on the shortest
 * such path. {@link ArtifactGraphRule} owns the id checks and hands the walk the reference errors
 * to find.
 *
 * <p>The path walk of D4: an output is in the set a stage is entered with exactly when every path
 * from the start to the stage passes a producer of it, which is the intersection where paths meet
 * repeated until the sets stop changing. The walk computes that set one required id at a time, by
 * a breadth-first search from the start that does not go on from a producer of the id: a stage
 * the search reaches is entered without the id on some path, and the search's tree gives the
 * shortest such path, which the error names. A search visits each stage and each edge once and
 * stops by construction, so there is no fixed point to iterate and no count of rounds to bound;
 * each id is searched at most once. A stage no path reaches is {@link TransitionGraphRule}'s to
 * refuse and is held to no path here; an edge to an undeclared stage is that rule's too and is not
 * followed. An empty main line has no start; {@link StageOrderRule} refuses it and no path is
 * walked.
 *
 * <p>Implements FR4 (the reference clauses) and the DAG-consistency clause of FR3 of
 * load-pipeline-config; FR4 of add-signal-transitions.
 */
final class ArtifactPathWalk {

    /** The predecessor of the start, which has none. */
    private static final int NONE = -1;

    /** The predecessor of a stage the search does not enter. */
    private static final int UNREACHED = -2;

    private final List<StageDefinition> stages;
    private final SequencedMap<String, List<Integer>> declarations;
    private final TransitionGraph graph;

    /** Whether the main line has a first stage to start from; else no path is walked. */
    private final boolean hasStart;

    /** Each walked id's search, computed once. */
    private final Map<String, int[]> searches = new HashMap<>();

    ArtifactPathWalk(
            List<StageDefinition> stages,
            SequencedMap<String, List<Integer>> declarations,
            TransitionGraph graph,
            boolean hasStart) {
        this.stages = stages;
        this.declarations = declarations;
        this.graph = graph;
        this.hasStart = hasStart;
    }

    /**
     * A breadth-first search from the start that does not go on from a stage in {@code
     * producers}: each stage's predecessor on the shortest path from the start that enters it
     * with no producer before it, {@link #NONE} for the start, {@link #UNREACHED} for a stage
     * no such path enters (no path at all, or a producer on every path).
     */
    private int[] search(List<Integer> producers) {
        boolean[] producing = new boolean[stages.size()];
        producers.forEach(stage -> producing[stage] = true);
        int[] previous = new int[stages.size()];
        Arrays.fill(previous, UNREACHED);
        previous[0] = NONE;
        Deque<Integer> queue = new ArrayDeque<>(List.of(0));
        while (!queue.isEmpty()) {
            int node = queue.removeFirst();
            if (producing[node]) {
                continue;
            }
            for (int next : graph.successors(node)) {
                if (next < graph.size() && previous[next] == UNREACHED) {
                    previous[next] = node;
                    queue.addLast(next);
                }
            }
        }
        return previous;
    }

    List<ConfigError> referenceErrors() {
        List<ConfigError> errors = new ArrayList<>();
        for (int consumer = 0; consumer < stages.size(); consumer++) {
            for (ArtifactInput input : stages.get(consumer).inputs()) {
                if (input instanceof ArtifactInput.Internal internal) {
                    checkReference(consumer, internal, errors);
                }
            }
        }
        return errors;
    }

    /** Classifies one internal reference: dangling, self, missing on a path, or sound. */
    private void checkReference(int consumerIndex, ArtifactInput.Internal input, List<ConfigError> errors) {
        String id = input.producerOutputId();
        String consumer = stages.get(consumerIndex).name();
        String where = "inputs[%s]".formatted(id);
        List<Integer> declaringStages = declarations.get(id);
        if (declaringStages == null) {
            errors.add(new ConfigError(
                    ArtifactGraphRule.manifest(consumer),
                    where,
                    "internal input references output id '%s', which no stage produces".formatted(id)));
            return;
        }
        if (declaringStages.stream().allMatch(stage -> stage == consumerIndex)) {
            errors.add(new ConfigError(
                    ArtifactGraphRule.manifest(consumer),
                    where,
                    "internal input references output id '%s', which is produced by stage '%s' itself; the producer must be another stage"
                            .formatted(id, consumer)));
            return;
        }
        if (input.optional() || !hasStart) {
            return;
        }
        int[] previous = searches.computeIfAbsent(id, _ -> search(declaringStages));
        if (previous[consumerIndex] == UNREACHED) {
            return;
        }
        String producers = declaringStages.size() == 1
                ? "stage '%s'".formatted(stages.get(declaringStages.getFirst()).name())
                : "stages " + graph.quoted(declaringStages, ", ");
        errors.add(new ConfigError(
                ArtifactGraphRule.manifest(consumer),
                where,
                ("required internal input '%s' of stage '%s' has no producer on the path %s: only %s produces it;"
                                + " mark the input 'optional: true', or declare a producer of '%s' on that path")
                        .formatted(
                                id, consumer, graph.quoted(pathTo(previous, consumerIndex), " -> "), producers, id)));
    }

    /** The shortest path from the start to the reached {@code target}, as stage indices. */
    private static List<Integer> pathTo(int[] previous, int target) {
        List<Integer> path = new ArrayList<>();
        for (int node = target; node != NONE; node = previous[node]) {
            path.addFirst(node);
        }
        return path;
    }
}
