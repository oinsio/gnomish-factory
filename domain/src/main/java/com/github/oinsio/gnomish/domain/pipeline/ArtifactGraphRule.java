package com.github.oinsio.gnomish.domain.pipeline;

import java.util.ArrayList;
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
 * <p>The path walk of D4, which finds the required inputs that have no producer on some path, is
 * {@link ArtifactPathWalk}'s.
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
        errors.addAll(new ArtifactPathWalk(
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

    /** The stage manifest a located error of this rule or of {@link ArtifactPathWalk} names. */
    static String manifest(String stageName) {
        return "stages/%s/stage.yaml".formatted(stageName);
    }
}
