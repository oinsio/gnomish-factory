package com.github.oinsio.gnomish.adapter.pipeline;

import com.github.oinsio.gnomish.domain.pipeline.ConfigError;
import com.github.oinsio.gnomish.domain.pipeline.MechanismFieldErrors;
import com.github.oinsio.gnomish.domain.pipeline.SignalGrammar;
import com.github.oinsio.gnomish.domain.pipeline.SignalSource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Structural shape validation of an already-parsed DTO (task 5.2, FR5): the
 * required fields the DTO&rarr;domain mapper (task 5.3) needs, and the two
 * raw-string enums Jackson accepts verbatim rather than rejecting during parse
 * — the executor {@code type} and the {@code advancement} mode. Because every
 * wire field is nullable (design D2), a missing required field deserializes to
 * {@code null}; an unknown enum value arrives as a raw string. Both become
 * located {@link ConfigError}s here (NFR-O1, UX2), so the mapper only ever sees
 * a structurally acceptable DTO.
 *
 * <p>Boundary — what is deliberately NOT checked here (avoiding double-reporting
 * with the pure domain rules that already own these, design D6):
 *
 * <ul>
 *   <li>{@code config.yaml} {@code schemaVersion} presence &mdash;
 *       {@code SchemaVersionRule} (task 4.1);</li>
 *   <li>an empty {@code pipeline.yaml} stage list &mdash; {@code StageOrderRule}
 *       (task 4.2); only an <em>absent</em> {@code stages} key (a shape problem)
 *       is caught here;</li>
 *   <li>a blank executor/judge {@code model} and {@code external}/{@code judge}
 *       value ranges &mdash; {@code StageSanityRule} (task 4.4);</li>
 *   <li>artifact-id uniqueness and reference resolution &mdash;
 *       {@code ArtifactGraphRule} (task 4.3); only a <em>missing</em> output
 *       {@code id} or internal {@code producerOutputId} (both of which the graph
 *       rule assumes present) is caught here;</li>
 *   <li>referenced-file existence &mdash; the loader's I/O checks (task 6.3).</li>
 * </ul>
 *
 * <p>All shape problems of one file are reported in a single pass (FR8, UX1),
 * in declaration order (NFR-R1). The verify checks and inputs/outputs sections
 * are optional at this layer: an absent section is not a structural problem.
 *
 * <p><b>The sandbox block cannot weaken isolation (FR14 of add-sandbox-core; FR10 of
 * harden-verification-integrity).</b> This tier
 * also enforces, through {@link ExecutorBlockShape} (the shape of every executor block), that a stage's Mechanism {@code sandbox} block never names a
 * {@code binding} — adapter binding and any weakening are operator-only,
 * living solely in factory installation config; a repo may only declare needs. It is caught here, at the wire, so
 * the mapper never carries a repo-declared binding into the domain.
 *
 * <p>A Mechanism field declared blank where its declaration is the fault — a {@code model} on a
 * {@code command} stage, a {@code command} on any other — is {@link BlankMechanismFields}'s, since
 * the mapping erases it before the domain rule could see it.
 *
 * <p>Implements FR5 of load-pipeline-config; FR14 of add-sandbox-core (the
 * sandbox check that refuses a binding); FR1, FR2 of add-command-executor (the {@code command} token and
 * the blank Mechanism fields); FR13, UX1 of extract-agent-round-runner (the same block checks for a
 * {@code judge} check's executor block); FR1 of add-decision-arbiter (and for a {@code decisions:}
 * section's); FR1, FR2, FR7 of add-signal-transitions (the shape of an {@code on:} rule, the {@code
 * side:} list beside the main line, and the transition limits kept to {@code config.yaml}).
 */
public final class StructuralValidation {

    private static final String PIPELINE = "pipeline.yaml";

    /** The known advancement wire values (the domain {@code AdvancementMode} enum). */
    private static final List<String> ADVANCEMENT_MODES = List.of("auto", "manual");

    /** The source words a rule's {@code by} list may spell, from their one owner. */
    private static final List<String> SIGNAL_SOURCES =
            Arrays.stream(SignalSource.values()).map(SignalSource::wire).toList();

    private StructuralValidation() {}

    /**
     * Checks {@code pipeline.yaml} shape: the {@code stages} key must be present
     * (non-null). An empty list, or a name repeated in it, is left to {@code StageOrderRule} (task
     * 4.2). The optional {@code side} list holds each name once and no name of {@code stages}
     * (FR2 of add-signal-transitions).
     *
     * <p>Implements FR5 of load-pipeline-config; FR2 of add-signal-transitions.
     *
     * @param pipeline the parsed {@code pipeline.yaml} DTO
     * @return the located errors: an absent {@code stages}, then each side name repeated or also on
     *     the main line, in {@code side} order; immutable
     */
    public static List<ConfigError> checkPipeline(PipelineDto pipeline) {
        List<ConfigError> errors = new ArrayList<>();
        List<String> stages = pipeline.stages();
        if (stages == null) {
            errors.add(new ConfigError(PIPELINE, "stages", "missing required field 'stages'"));
        }
        checkSide(errors, stages == null ? Set.of() : new HashSet<>(stages), pipeline.side());
        return List.copyOf(errors);
    }

    private static void checkSide(List<ConfigError> errors, Set<String> mainLine, @Nullable List<String> side) {
        if (side == null) {
            return;
        }
        SequencedMap<String, Integer> occurrences = new LinkedHashMap<>();
        for (String name : side) {
            occurrences.merge(name, 1, Integer::sum);
        }
        for (Map.Entry<String, Integer> occurrence : occurrences.entrySet()) {
            String name = occurrence.getKey();
            String where = "side[%s]".formatted(name);
            if (mainLine.contains(name)) {
                errors.add(new ConfigError(
                        PIPELINE,
                        where,
                        "stage '%s' is listed under both 'stages' and 'side'; list it under one of them"
                                .formatted(name)));
            }
            if (occurrence.getValue() > 1) {
                errors.add(new ConfigError(
                        PIPELINE,
                        where,
                        "duplicate side stage name '%s' declared %d times; stage names must be unique"
                                .formatted(name, occurrence.getValue())));
            }
        }
    }

    /**
     * Checks one {@code stage.yaml} manifest's shape: the required
     * scalar sections ({@code purpose}, {@code executor} with its {@code type},
     * {@code instructions}, {@code advancement}), the two raw-string enums, the
     * per-element required ids of any declared outputs/internal inputs, and the
     * shape of each {@code judge} check's and the {@code decisions:} section's executor block.
     *
     * <p>Implements FR5 of load-pipeline-config.
     *
     * @param file the manifest path relative to the {@code .gnomish/} root
     * @param stage the parsed {@code stage.yaml} DTO
     * @return every shape problem of this stage, in declaration order; immutable
     */
    public static List<ConfigError> checkStage(String file, StageDto stage) {
        List<ConfigError> errors = new ArrayList<>();
        requirePresent(errors, file, "purpose", stage.purpose());
        checkInputs(errors, file, stage.inputs());
        checkOutputs(errors, file, stage.outputs());
        if (stage.executor() == null) {
            errors.add(new ConfigError(file, MechanismFieldErrors.STAGE_BLOCK, "missing required field 'executor'"));
        } else {
            ExecutorBlockShape.check(errors, file, MechanismFieldErrors.STAGE_BLOCK, stage.executor());
        }
        requirePresent(errors, file, "instructions", stage.instructions());
        checkAdvancement(errors, file, stage.advancement());
        ExecutorBlockShape.checkJudges(errors, file, stage.verify());
        ExecutorBlockShape.checkDecisions(errors, file, stage.decisions());
        checkStageAutonomy(errors, file, stage.autonomy());
        checkTransitionRules(errors, file, stage.on());
        return List.copyOf(errors);
    }

    /**
     * The two transition limits are {@code config.yaml} keys (FR7 of add-signal-transitions): a
     * stage bounds a rule by the rule's own {@code limit}, so its {@code autonomy} block declaring
     * either is refused rather than silently ignored.
     */
    private static void checkStageAutonomy(List<ConfigError> errors, String file, @Nullable AutonomyDto autonomy) {
        if (autonomy == null) {
            return;
        }
        refuseConfigKey(errors, file, "transitionRuleLimit", autonomy.transitionRuleLimit());
        refuseConfigKey(errors, file, "transitionTaskLimit", autonomy.transitionTaskLimit());
    }

    private static void refuseConfigKey(List<ConfigError> errors, String file, String key, @Nullable Integer value) {
        if (value != null) {
            errors.add(new ConfigError(
                    file,
                    "autonomy." + key,
                    "'%s' is a config.yaml key; a stage declares a rule's own 'limit' under 'on'".formatted(key)));
        }
    }

    /**
     * The shape of each {@code on:} rule, in declaration order (FR1 of add-signal-transitions): a
     * rule stands under a name the signal grammar admits ({@link SignalGrammar}), is declared, names its {@code goto}, lists at least one known source under {@code by},
     * and declares a non-blank {@code option} exactly when {@code by} lists {@code arbiter}. That
     * the target is a declared stage is the graph rule's concern; a limit's range is the mapper's.
     */
    private static void checkTransitionRules(
            List<ConfigError> errors, String file, @Nullable Map<String, @Nullable TransitionRuleDto> on) {
        if (on == null) {
            return;
        }
        for (Map.Entry<String, @Nullable TransitionRuleDto> entry : on.entrySet()) {
            String signal = entry.getKey();
            String where = "on." + signal;
            if (!SignalGrammar.admits(signal)) {
                errors.add(new ConfigError(
                        file, where, "'%s' is not a signal name; %s".formatted(signal, SignalGrammar.STATEMENT)));
            }
            TransitionRuleDto rule = entry.getValue();
            if (rule == null) {
                errors.add(new ConfigError(
                        file, where, "signal '%s' declares no rule; declare 'goto' and 'by'".formatted(signal)));
                continue;
            }
            if (isBlank(rule.target())) {
                errors.add(new ConfigError(file, where + ".goto", "missing required field 'goto'"));
            }
            checkSources(errors, file, signal, rule.by());
            checkOption(errors, file, signal, rule);
        }
    }

    private static void checkSources(List<ConfigError> errors, String file, String signal, @Nullable List<String> by) {
        String where = "on.%s.by".formatted(signal);
        if (by == null || by.isEmpty()) {
            errors.add(new ConfigError(
                    file,
                    where,
                    "rule '%s' lists no source under 'by'; allowed sources are %s"
                            .formatted(signal, join(SIGNAL_SOURCES))));
            return;
        }
        for (int i = 0; i < by.size(); i++) {
            String source = by.get(i);
            if (!SIGNAL_SOURCES.contains(source)) {
                errors.add(new ConfigError(
                        file,
                        "%s[%d]".formatted(where, i),
                        "rule '%s' lists unknown source '%s'; allowed sources are %s"
                                .formatted(signal, source, join(SIGNAL_SOURCES))));
            }
        }
    }

    private static void checkOption(List<ConfigError> errors, String file, String signal, TransitionRuleDto rule) {
        List<String> by = rule.by();
        boolean byArbiter = by != null && by.contains(SignalSource.ARBITER.wire());
        boolean hasOption = !isBlank(rule.option());
        String where = "on.%s.option".formatted(signal);
        if (byArbiter && !hasOption) {
            errors.add(new ConfigError(
                    file,
                    where,
                    "rule '%s' lists 'arbiter' under 'by' and declares no 'option'; declare the text offered to the arbiter"
                            .formatted(signal)));
        } else if (!byArbiter && rule.option() != null) {
            errors.add(new ConfigError(
                    file,
                    where,
                    "rule '%s' declares 'option' but does not list 'arbiter' under 'by'; remove 'option' or add 'arbiter'"
                            .formatted(signal)));
        }
    }

    private static boolean isBlank(@Nullable String value) {
        return value == null || value.isBlank();
    }

    private static void checkInputs(List<ConfigError> errors, String file, @Nullable List<ArtifactInputDto> inputs) {
        if (inputs == null) {
            return;
        }
        for (int i = 0; i < inputs.size(); i++) {
            if (inputs.get(i) instanceof ArtifactInputDto.Internal internal && internal.producerOutputId() == null) {
                errors.add(new ConfigError(
                        file, "inputs[%d].producerOutputId".formatted(i), "missing required field 'producerOutputId'"));
            }
        }
    }

    private static void checkOutputs(List<ConfigError> errors, String file, @Nullable List<ArtifactOutputDto> outputs) {
        if (outputs == null) {
            return;
        }
        for (int i = 0; i < outputs.size(); i++) {
            if (outputs.get(i).id() == null) {
                errors.add(new ConfigError(file, "outputs[%d].id".formatted(i), "missing required field 'id'"));
            }
        }
    }

    private static void checkAdvancement(List<ConfigError> errors, String file, @Nullable String advancement) {
        if (advancement == null) {
            errors.add(new ConfigError(file, "advancement", "missing required field 'advancement'"));
            return;
        }
        if (!ADVANCEMENT_MODES.contains(advancement)) {
            errors.add(new ConfigError(
                    file,
                    "advancement",
                    "unknown advancement '%s'; known modes are %s".formatted(advancement, join(ADVANCEMENT_MODES))));
        }
    }

    private static void requirePresent(List<ConfigError> errors, String file, String field, @Nullable String value) {
        if (value == null) {
            errors.add(new ConfigError(file, field, "missing required field '%s'".formatted(field)));
        }
    }

    private static String join(List<String> values) {
        return String.join(", ", values);
    }
}
