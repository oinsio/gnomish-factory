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
import java.util.StringJoiner;
import java.util.stream.IntStream;

/**
 * The law's transition graph as index arrays, the one graph both load checks over it walk: {@link
 * TransitionGraphRule} (the structure of D3 of add-signal-transitions) and {@link
 * ArtifactGraphRule} (the availability of inputs on every path, D4).
 *
 * <p>Node {@code i < size()} is the {@code i}-th stage of {@link PipelineStages#all}, the main
 * line's then the side list's; node {@code size()} is the end. A stage's edges are its exit (a
 * main-line stage's is the next stage of the main line, the last one's the end; a side stage's is
 * its declared {@code exit:}) and the target of each of its transition rules. The start is node 0,
 * the first stage of the main line. An edge whose target is not a declared stage is left out of
 * the successors and marked on its node, taken to reach the end; building the graph records a
 * located error for each declared target that names no stage ({@link #targetErrors}).
 *
 * <p>Implements FR3, FR4, NFR-P1 of add-signal-transitions.
 */
final class TransitionGraph {

    /** The successor index of an edge whose target is not a declared stage. */
    private static final int UNKNOWN = -1;

    private final List<String> names;
    private final int end;

    /** Each node's exit successor: a node, {@link #end}, or {@link #UNKNOWN}. */
    private final int[] exit;

    /** Each node's successors through its rules whose target is declared. */
    private final List<List<Integer>> ruleTargets;

    /** Whether a node has an edge whose target is unknown, taken to reach the end. */
    private final boolean[] unknownEdge;

    private final List<ConfigError> targetErrors;

    private TransitionGraph(List<String> names) {
        this.names = names;
        this.end = names.size();
        this.exit = new int[end];
        this.ruleTargets = new ArrayList<>();
        this.unknownEdge = new boolean[end];
        this.targetErrors = new ArrayList<>();
    }

    /**
     * Builds the graph of {@code model}.
     *
     * @param model the pipeline definition, main line and side stages
     * @return the graph, with an error for each rule {@code goto} or side {@code exit} naming no
     *     declared stage
     */
    static TransitionGraph of(PipelineDefinition model) {
        List<StageDefinition> stages = PipelineStages.all(model);
        TransitionGraph graph =
                new TransitionGraph(stages.stream().map(StageDefinition::name).toList());
        Map<String, Integer> index = new HashMap<>();
        for (int node = 0; node < stages.size(); node++) {
            index.putIfAbsent(stages.get(node).name(), node);
        }
        int mainLineSize = model.stages().size();
        for (int node = 0; node < stages.size(); node++) {
            StageDefinition stage = stages.get(node);
            graph.exit[node] = node < mainLineSize
                    ? (node + 1 < mainLineSize ? node + 1 : graph.end)
                    : sideExit(stage, index, graph.end, graph.targetErrors);
            List<Integer> targets = new ArrayList<>();
            for (TransitionRule rule : stage.transitionRules()) {
                Integer target = index.get(rule.target());
                if (target == null) {
                    if (!rule.target().isBlank()) {
                        graph.targetErrors.add(undeclaredGoto(stage.name(), rule));
                    }
                    graph.unknownEdge[node] = true;
                } else {
                    targets.add(target);
                }
            }
            graph.ruleTargets.add(targets);
            if (graph.exit[node] == UNKNOWN) {
                graph.unknownEdge[node] = true;
            }
        }
        return graph;
    }

    private static int sideExit(StageDefinition stage, Map<String, Integer> index, int end, List<ConfigError> errors) {
        return stage.exit()
                .map(exit -> switch (exit) {
                    case StageExit.End ignored -> end;
                    case StageExit.ToStage(String target) -> {
                        Integer node = index.get(target);
                        if (node == null) {
                            errors.add(new ConfigError(
                                    manifest(stage.name()),
                                    "exit",
                                    ("the exit of side stage '%s' names '%s', which is in neither 'stages' nor"
                                                    + " 'side' of pipeline.yaml; name a declared stage or 'end',"
                                                    + " or declare '%s'")
                                            .formatted(stage.name(), target, target)));
                            yield UNKNOWN;
                        }
                        yield node;
                    }
                })
                .orElse(UNKNOWN);
    }

    private static ConfigError undeclaredGoto(String stage, TransitionRule rule) {
        String signal = rule.signal().name();
        return new ConfigError(
                manifest(stage),
                "on.%s.goto".formatted(signal),
                ("the rule for signal '%s' of stage '%s' goes to '%s', which is in neither 'stages' nor 'side'"
                                + " of pipeline.yaml; name a declared stage in 'goto', or declare '%s'")
                        .formatted(signal, stage, rule.target(), rule.target()));
    }

    private static String manifest(String stage) {
        return "stages/%s/stage.yaml".formatted(stage);
    }

    /** The located errors of the declared targets that name no stage, in stage then rule order. */
    List<ConfigError> targetErrors() {
        return List.copyOf(targetErrors);
    }

    /** The number of stages; also the index of the end node. */
    int size() {
        return end;
    }

    String name(int node) {
        return names.get(node);
    }

    String quoted(List<Integer> nodes, String separator) {
        StringJoiner joined = new StringJoiner(separator);
        nodes.forEach(node -> joined.add("'" + name(node) + "'"));
        return joined.toString();
    }

    /**
     * The successors of {@code node} through declared targets: its exit, then its rules; the end
     * is {@link #size()}.
     */
    List<Integer> successors(int node) {
        List<Integer> successors = new ArrayList<>(ruleTargets.get(node).size() + 1);
        if (exit[node] != UNKNOWN) {
            successors.add(exit[node]);
        }
        successors.addAll(ruleTargets.get(node));
        return successors;
    }

    /** The stages a breadth-first search from {@code start} reaches. */
    boolean[] forwardFrom(int start) {
        boolean[] reached = new boolean[end];
        Deque<Integer> queue = new ArrayDeque<>(List.of(start));
        reached[start] = true;
        while (!queue.isEmpty()) {
            for (int next : successors(queue.removeFirst())) {
                if (next < end && !reached[next]) {
                    reached[next] = true;
                    queue.addLast(next);
                }
            }
        }
        return reached;
    }

    /**
     * The stages from which no path reaches the end: a backward search from the end and from
     * every stage with an unknown edge, over the reversed edges.
     */
    boolean[] withoutPathToEnd() {
        List<List<Integer>> predecessors = new ArrayList<>();
        for (int node = 0; node <= end; node++) {
            predecessors.add(new ArrayList<>());
        }
        boolean[] reachesEnd = new boolean[end + 1];
        Deque<Integer> queue = new ArrayDeque<>(List.of(end));
        reachesEnd[end] = true;
        for (int node = 0; node < end; node++) {
            for (int next : successors(node)) {
                predecessors.get(next).add(node);
            }
            if (unknownEdge[node]) {
                reachesEnd[node] = true;
                queue.addLast(node);
            }
        }
        while (!queue.isEmpty()) {
            for (int previous : predecessors.get(queue.removeFirst())) {
                if (!reachesEnd[previous]) {
                    reachesEnd[previous] = true;
                    queue.addLast(previous);
                }
            }
        }
        boolean[] dead = new boolean[end];
        for (int node = 0; node < end; node++) {
            dead[node] = !reachesEnd[node];
        }
        return dead;
    }

    /**
     * The {@code dead} stages split into groups joined by edges in either direction between them,
     * each in node order, the groups in the order of their first node: a union-find over the edges
     * between dead stages. No edge of a dead stage leads to the end, so every successor of one is a
     * stage.
     */
    List<List<Integer>> deadGroups(boolean[] dead) {
        int[] parent = IntStream.range(0, end).toArray();
        for (int node = 0; node < end; node++) {
            if (dead[node]) {
                for (int next : successors(node)) {
                    if (dead[next]) {
                        parent[root(parent, node)] = root(parent, next);
                    }
                }
            }
        }
        SequencedMap<Integer, List<Integer>> groups = new LinkedHashMap<>();
        for (int node = 0; node < end; node++) {
            if (dead[node]) {
                groups.computeIfAbsent(root(parent, node), root -> new ArrayList<>())
                        .add(node);
            }
        }
        return List.copyOf(groups.values());
    }

    /** The representative of {@code node}'s group, compressing the path to it. */
    private static int root(int[] parent, int node) {
        if (parent[node] != node) {
            parent[node] = root(parent, parent[node]);
        }
        return parent[node];
    }

    /**
     * The cycles made of exit edges alone. Every node has at most one exit, so a walk along exits
     * from each unvisited node either ends or closes one cycle; each cycle is listed from the node
     * at which its walk entered it, in exit order.
     */
    List<List<Integer>> exitCycles() {
        int[] walk = new int[end];
        Arrays.fill(walk, UNKNOWN);
        List<List<Integer>> cycles = new ArrayList<>();
        for (int first = 0; first < end; first++) {
            if (walk[first] != UNKNOWN) {
                continue;
            }
            int node = first;
            while (node != end && node != UNKNOWN && walk[node] == UNKNOWN) {
                walk[node] = first;
                node = exit[node];
            }
            if (node != end && node != UNKNOWN && walk[node] == first) {
                List<Integer> cycle = new ArrayList<>();
                int member = node;
                do {
                    cycle.add(member);
                    member = exit[member];
                } while (member != node);
                cycles.add(cycle);
            }
        }
        return cycles;
    }
}
