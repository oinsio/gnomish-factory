package com.github.oinsio.gnomish.domain.pipeline;

import java.util.ArrayList;
import java.util.List;

/**
 * The pure rule over the law's transition graph (design D3 of add-signal-transitions): refuses a
 * pipeline whose graph is provably broken, so a dead end is found at load and not hours into a
 * task.
 *
 * <p>The graph is {@link TransitionGraph}, shared with {@link ArtifactGraphRule}: a node per
 * stage, the main line's then the side list's ({@link PipelineStages#all}), and one node for the
 * end. A stage's edges are its exit (a main-line stage's is the next stage of the main line, the
 * last one's the end; a side stage's is its declared {@code exit:}) and the target of each of its
 * transition rules. The start is the first stage of the main line. Four checks run, in this order, each reported as a located {@link ConfigError}
 * that says what is wrong, where, and one way to fix it (UX1):
 *
 * <ol>
 *   <li>a rule's {@code goto} or a side stage's {@code exit} names no declared stage;</li>
 *   <li>a side stage is reached by no path from the start;</li>
 *   <li>a stage has no path to the end: one error per connected group of such stages;</li>
 *   <li>a cycle made of exits alone, which holds no transition rule and so no count that would
 *       stop it.</li>
 * </ol>
 *
 * <p>A signal declared with no rule never reaches the model (the loader's structural tier refuses
 * it), and the required-input check of D4 is {@link ArtifactGraphRule}'s.
 *
 * <p>Only what is provable is refused: an edge whose target is unknown (an undeclared target, or a
 * blank {@code goto} or a side stage declaring no exit, both of which the manifest checks refuse
 * and this rule leaves to them) is taken to reach the end, so one wrong name yields one error and
 * not a cascade. An empty main line has no start; {@link StageOrderRule} refuses it and this rule
 * reports nothing.
 *
 * <p>Every check is a graph search visiting each node and each edge a bounded number of times, and
 * the trapped stages are grouped by a union-find with path compression: linear in stages plus rules
 * up to that grouping's near-constant factor (NFR-P1).
 *
 * <p>Implements FR3, NFR-P1, UX1 of add-signal-transitions.
 */
public final class TransitionGraphRule {

    private static final String PIPELINE_FILE = "pipeline.yaml";

    private TransitionGraphRule() {}

    /**
     * Judges the transition graph of {@code model}.
     *
     * <p>Implements FR3, NFR-P1, UX1 of add-signal-transitions.
     *
     * @param model the pipeline definition, main line and side stages
     * @return the located errors in the order of the four checks; immutable, empty for a sound
     *     graph or an empty main line
     */
    public static List<ConfigError> validate(PipelineDefinition model) {
        if (model.stages().isEmpty()) {
            return List.of();
        }
        List<ConfigError> errors = new ArrayList<>();
        TransitionGraph graph = TransitionGraph.of(model);
        errors.addAll(graph.targetErrors());
        errors.addAll(unreachable(graph, model.stages().size()));
        errors.addAll(withoutEnd(graph));
        errors.addAll(exitCycles(graph));
        return List.copyOf(errors);
    }

    /** The side stages no path from the first main-line stage reaches. */
    private static List<ConfigError> unreachable(TransitionGraph graph, int mainLineSize) {
        boolean[] reached = graph.forwardFrom(0);
        List<ConfigError> errors = new ArrayList<>();
        for (int node = mainLineSize; node < graph.size(); node++) {
            if (!reached[node]) {
                String name = graph.name(node);
                errors.add(new ConfigError(
                        PIPELINE_FILE,
                        "side[%s]".formatted(name),
                        ("side stage '%s' is reached by no path from the start of the pipeline: no rule or exit of a"
                                        + " reachable stage leads to it; add a rule whose 'goto' is '%s' to a stage"
                                        + " the pipeline reaches, or remove '%s'")
                                .formatted(name, name, name)));
            }
        }
        return errors;
    }

    /** One error per connected group of stages from which no path reaches the end. */
    private static List<ConfigError> withoutEnd(TransitionGraph graph) {
        List<ConfigError> errors = new ArrayList<>();
        for (List<Integer> group : graph.deadGroups(graph.withoutPathToEnd())) {
            errors.add(new ConfigError(
                    manifest(graph.name(group.getFirst())),
                    "exit",
                    ("stages %s have no path to the end of the pipeline: every exit and rule of them leads only"
                                    + " to one another; give one of them an exit that reaches the end, or a rule"
                                    + " to a stage that does")
                            .formatted(graph.quoted(group, ", "))));
        }
        return errors;
    }

    /** One error per cycle made of exits alone, located on the cycle's first stage. */
    private static List<ConfigError> exitCycles(TransitionGraph graph) {
        List<ConfigError> errors = new ArrayList<>();
        for (List<Integer> cycle : graph.exitCycles()) {
            List<Integer> closed = new ArrayList<>(cycle);
            closed.add(cycle.getFirst());
            errors.add(new ConfigError(
                    manifest(graph.name(cycle.getFirst())),
                    "exit",
                    ("stages %s form a cycle of exits with no transition rule on it, so a task would loop"
                                    + " without end; a cycle must pass a transition rule, which is counted: give one"
                                    + " of these stages an exit that leaves the cycle")
                            .formatted(graph.quoted(closed, " -> "))));
        }
        return errors;
    }

    private static String manifest(String stage) {
        return "stages/%s/stage.yaml".formatted(stage);
    }
}
