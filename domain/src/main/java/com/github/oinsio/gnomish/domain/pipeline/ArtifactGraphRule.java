package com.github.oinsio.gnomish.domain.pipeline;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;
import java.util.stream.Collectors;

/**
 * The pure artifact-graph consistency rule (design D4 of add-signal-transitions): validates the
 * artifact graph <em>against</em> the law's transition graph ({@link TransitionGraph}: the main
 * line, the side stages, every exit and every rule), never deriving order from it. Output {@code
 * id}s must be unique across the whole pipeline, side stages included. Every {@link
 * ArtifactInput.Internal} input must name an output some stage produces, and a stage other than the
 * consumer alone; a required one must be produced on every path from the start to its stage, an
 * optional one on none; {@link ArtifactInput.Source} inputs need no producer. Problems are located
 * {@link ConfigError}s naming the stage manifest where the offending declaration lives (NFR-O1,
 * UX2), never thrown (design D3 of load-pipeline-config).
 *
 * <p>The path walk of D4: an output is in the set a stage is entered with exactly when every path
 * from the start to the stage passes a producer of it, which is the intersection where paths meet
 * repeated until the sets stop changing. The rule computes that set one required id at a time, by
 * a breadth-first search from the start that does not go on from a producer of the id: a stage
 * the search reaches is entered without the id on some path, and the search's tree gives the
 * shortest such path, which the error names. A search visits each stage and each edge once and
 * stops by construction, so there is no fixed point to iterate and no count of rounds to bound;
 * each id is searched at most once. A stage no path reaches is {@link TransitionGraphRule}'s to
 * refuse and is held to no path here; an edge to an undeclared stage is that rule's too and is not
 * followed. An empty main line has no start; {@link StageOrderRule} refuses it and no path is
 * walked.
 *
 * <p>Duplicate reporting contract: each duplicated id is reported exactly once — not per
 * occurrence — located at the <em>first</em> declaring stage's manifest and naming every declaring
 * stage in declaration order (the same stage twice for a within-stage duplicate). Under duplicates
 * the walk stays deterministic: any producer of the id adds it.
 *
 * <p>Error order is deterministic (NFR-R1): duplicate errors first, in first-declaration order;
 * then reference errors in stage order ({@link PipelineStages#all}), then input declaration order.
 *
 * <p>Implements FR4, FR6 (artifact-id clauses) and the DAG-consistency clause of FR3 of
 * load-pipeline-config; FR4 of add-signal-transitions.
 */
public final class ArtifactGraphRule {

    /** The predecessor of the start, which has none. */
    private static final int NONE = -1;

    /** The predecessor of a stage the search does not enter. */
    private static final int UNREACHED = -2;

    private ArtifactGraphRule() {}

    /**
     * Validates the artifact graph of {@code model} against its transition graph: unique output
     * ids and internal inputs produced where they are read yield no errors; each duplicated id and
     * each unresolved reference yields exactly one located {@link ConfigError} per the contracts
     * above.
     *
     * <p>Implements FR4, FR6 (artifact-id clauses) and the DAG-consistency clause of FR3 of
     * load-pipeline-config; FR4 of add-signal-transitions.
     *
     * @param model the pipeline definition, main line and side stages
     * @return the located errors; immutable, empty for a consistent artifact graph
     */
    public static List<ConfigError> validate(PipelineDefinition model) {
        List<StageDefinition> stages = PipelineStages.all(model);
        SequencedMap<String, List<Integer>> declarations = declarationsById(stages);
        List<ConfigError> errors = new ArrayList<>(duplicateIdErrors(stages, declarations));
        errors.addAll(new Walk(
                        stages,
                        declarations,
                        TransitionGraph.of(model),
                        !model.stages().isEmpty())
                .referenceErrors());
        return List.copyOf(errors);
    }

    /** Output ids mapped to the declaring stage indices, both in declaration order. */
    private static SequencedMap<String, List<Integer>> declarationsById(List<StageDefinition> stages) {
        SequencedMap<String, List<Integer>> declarations = new LinkedHashMap<>();
        for (int stageIndex = 0; stageIndex < stages.size(); stageIndex++) {
            for (ArtifactOutput output : stages.get(stageIndex).outputs()) {
                declarations
                        .computeIfAbsent(output.id(), _ -> new ArrayList<>())
                        .add(stageIndex);
            }
        }
        return declarations;
    }

    private static List<ConfigError> duplicateIdErrors(
            List<StageDefinition> stages, SequencedMap<String, List<Integer>> declarations) {
        List<ConfigError> errors = new ArrayList<>();
        for (Map.Entry<String, List<Integer>> declared : declarations.entrySet()) {
            List<Integer> declaringStages = declared.getValue();
            if (declaringStages.size() > 1) {
                String stageNames = declaringStages.stream()
                        .map(stageIndex ->
                                "'%s'".formatted(stages.get(stageIndex).name()))
                        .collect(Collectors.joining(", "));
                errors.add(new ConfigError(
                        manifest(stages.get(declaringStages.getFirst()).name()),
                        "outputs[%s]".formatted(declared.getKey()),
                        "duplicate output id '%s' declared %d times by stages %s; output ids must be unique across the pipeline"
                                .formatted(declared.getKey(), declaringStages.size(), stageNames)));
            }
        }
        return errors;
    }

    private static String manifest(String stageName) {
        return "stages/%s/stage.yaml".formatted(stageName);
    }

    /**
     * The path walk over one pipeline, one output id at a time: for an id, the stages a path from
     * the start reaches before any stage producing the id, each with its predecessor on the
     * shortest such path.
     */
    private static final class Walk {

        private final List<StageDefinition> stages;
        private final SequencedMap<String, List<Integer>> declarations;
        private final TransitionGraph graph;

        /** Whether the main line has a first stage to start from; else no path is walked. */
        private final boolean hasStart;

        /** Each walked id's search, computed once. */
        private final Map<String, int[]> searches = new HashMap<>();

        Walk(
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
                        manifest(consumer),
                        where,
                        "internal input references output id '%s', which no stage produces".formatted(id)));
                return;
            }
            if (declaringStages.stream().allMatch(stage -> stage == consumerIndex)) {
                errors.add(new ConfigError(
                        manifest(consumer),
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
                    ? "stage '%s'"
                            .formatted(stages.get(declaringStages.getFirst()).name())
                    : "stages " + graph.quoted(declaringStages, ", ");
            errors.add(new ConfigError(
                    manifest(consumer),
                    where,
                    ("required internal input '%s' of stage '%s' has no producer on the path %s: only %s produces it;"
                                    + " mark the input 'optional: true', or declare a producer of '%s' on that path")
                            .formatted(
                                    id,
                                    consumer,
                                    graph.quoted(pathTo(previous, consumerIndex), " -> "),
                                    producers,
                                    id)));
        }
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
