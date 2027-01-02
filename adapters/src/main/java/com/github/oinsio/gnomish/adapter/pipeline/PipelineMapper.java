package com.github.oinsio.gnomish.adapter.pipeline;

import com.github.oinsio.gnomish.app.ConnectionProfiles;
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits;
import com.github.oinsio.gnomish.domain.pipeline.ConfigError;
import com.github.oinsio.gnomish.domain.pipeline.ExecutorDeclaration;
import com.github.oinsio.gnomish.domain.pipeline.MechanismFieldErrors;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.domain.pipeline.Sandbox;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import com.github.oinsio.gnomish.domain.pipeline.StageExit;
import com.github.oinsio.gnomish.domain.pipeline.TrackerConfig;
import com.github.oinsio.gnomish.domain.pipeline.TransitionLimits;
import com.github.oinsio.gnomish.domain.verification.ProtectedGlob;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import org.jspecify.annotations.Nullable;

/**
 * Maps structurally-valid adapter DTOs into the pure domain
 * {@link PipelineDefinition} (task 5.3, design D2). It runs after
 * {@link StructuralParse}/{@link StructuralValidation} have guaranteed the DTOs'
 * shape (required fields present, enums known, discriminators valid — task 5.2,
 * FR5), so the enum and discriminator switches here are total and never a
 * validation concern.
 *
 * <p>Two mapping contracts settle this task's open questions:
 *
 * <ul>
 *   <li><b>Attempt-limit resolution (FR7).</b> The {@code config.yaml} default is
 *       {@code @Nullable Integer}; {@link AutonomyLimits#resolve(int, Integer)}
 *       needs an {@code int}, so an absent default maps to {@code 0}. A stage
 *       with no override then resolves to {@code 0}, which {@code StageSanityRule}
 *       (task 4.4) flags as a non-positive located error — the mapper never
 *       throws for a missing limit (design D3: validation is data, not an
 *       exception).</li>
 *   <li><b>Null &rarr; blank-string / empty (the 5.2&harr;5.3 boundary).</b> Where
 *       a wire field is {@code null}, the mapper hands the domain a blank string
 *       or an empty collection, so the pure domain rules (tasks 4.x) report the
 *       semantic problem (blank model, blank id, empty order) rather than the
 *       mapper crashing.</li>
 * </ul>
 *
 * <p><b>Duration parsing (FR11, deferred here by task 5.1).</b> The one place the
 * mapper can genuinely fail on structurally-valid input is a malformed
 * {@code external} timing string ({@code interval}/{@code timeout}). Rather than
 * throw, the mapper returns a {@link Result}: on success the mapped
 * {@link PipelineDefinition} with an empty error list; on any malformed duration
 * a {@code null} definition and the full list of located {@link ConfigError}s.
 * This composes into the loader's single-pass aggregation (task 6.5): the loader
 * concatenates these mapping errors with the structural and domain errors into
 * one {@code LoadOutcome}.
 *
 * <p><b>Settings (FR11, D5a).</b> Opaque {@code settings}/{@code params} maps are
 * already plain JDK types from Jackson's untyped binding (task 5.1); the mapper
 * copies them across defensively, so no Jackson type ever reaches the domain.
 *
 * <p>Order is preserved throughout: stages in {@code pipeline.yaml} order,
 * inputs/outputs/verify checks in {@code stage.yaml} declaration order.
 *
 * <p><b>Sandbox declarations (FR12, FR13 of add-sandbox-core).</b> The
 * Mechanism's {@code sandbox} block maps to the domain {@link Sandbox}; the
 * tighten-only {@code binding} violation is caught earlier by
 * {@link StructuralValidation} and never carried into the domain.
 *
 * <p><b>Executor declarations (FR9 of define-executor-contract).</b> The {@code config.yaml}
 * {@code executors:} section maps through {@link ExecutorDeclarations}, in declaration order.
 *
 * <p><b>Protected paths (FR2 of harden-verification-integrity).</b> The top-level {@code protected:}
 * globs map through {@link ProtectedDeclarations#globs}, which reads each by the one glob grammar
 * and appends a refused or law-tree glob as a located error, so no model is produced — the
 * shape of a malformed duration or an unknown severity; a stage's {@code allows-protected}
 * defaults to false and is judged after mapping, by {@link ProtectedDeclarations#check}.
 *
 * <p>Implements FR7, FR11, D2, D5a of load-pipeline-config; FR12, FR13 of add-sandbox-core (sandbox
 * mapping); FR9 of define-executor-contract; FR2 of harden-verification-integrity; FR1 of
 * add-decision-arbiter (a stage's {@code decisions:} section, through {@link StageDefinitionMapper});
 * FR1, FR2, FR7 of add-signal-transitions (a stage's {@code on:} rules, the side stages with their
 * {@code exit:}, and the two transition limits resolved beside the attempt limit).
 */
public final class PipelineMapper {

    private PipelineMapper() {}

    /**
     * One stage to map: its name (from the directory / {@code pipeline.yaml}
     * order, supplied by the loader) paired with its parsed manifest DTO.
     *
     * @param name the stage name, in {@code pipeline.yaml} order
     * @param dto the parsed, structurally-valid {@code stage.yaml} DTO
     */
    public record StageEntry(String name, StageDto dto) {}

    /**
     * The outcome of a mapping: either a fully mapped {@link PipelineDefinition}
     * (then {@link #errors()} is empty) or a {@code null} {@link #definition()}
     * with a non-empty list of located mapping errors (malformed durations).
     *
     * @param definition the mapped model, or {@code null} when mapping errored
     * @param errors the located mapping errors; empty exactly when a definition
     *     was produced
     */
    public record Result(@Nullable PipelineDefinition definition, List<ConfigError> errors) {

        public Result {
            errors = List.copyOf(errors);
        }
    }

    /**
     * Maps the config and ordered stage entries into a {@link Result}.
     *
     * <p>Implements FR7, FR11, D2, D5a of load-pipeline-config.
     *
     * @param config the parsed {@code config.yaml} DTO
     * @param entries the ordered stage entries, in {@code pipeline.yaml} order
     * @return a {@link Result} carrying the mapped definition, or the located
     *     mapping errors when a duration is malformed
     */
    public static Result map(ConfigDto config, List<StageEntry> entries) {
        return map(config, entries, ConnectionAdmission.of(ConnectionProfiles.none()));
    }

    /**
     * The connection-aware form (FR16, design D8 of add-plugin-architecture): identical, except
     * that the tracker subsection's {@code connection: <name>} reference is resolved against the
     * operator's named profiles, so the domain {@link TrackerConfig} always carries flat, inline
     * connection data.
     *
     * @param connections the operator-declared connection profiles, the adapters' endpoint
     *     declarations and the operator's in-process egress, which admit the tracker's endpoint
     *     (FR17, design D16 of migrate-verify-to-executor-contract); never null
     */
    public static Result map(ConfigDto config, List<StageEntry> entries, ConnectionAdmission connections) {
        return map(config, entries, List.of(), connections);
    }

    /**
     * The form with side stages (FR2 of add-signal-transitions): identical, except that {@code
     * sideEntries}, the stages of {@code pipeline.yaml}'s {@code side:} list, are mapped into
     * {@link PipelineDefinition#sideStages()}. A side stage declares its {@code exit:}; a main-line
     * stage declares none. The two transition limits resolve from {@code config.yaml}'s {@code
     * autonomy} block, each below 1 a located error naming its key (FR7).
     *
     * @param entries the main-line stage entries, in {@code pipeline.yaml} order
     * @param sideEntries the side stage entries, in {@code side:} order
     */
    public static Result map(
            ConfigDto config, List<StageEntry> entries, List<StageEntry> sideEntries, ConnectionAdmission connections) {
        int defaultLimit = attemptDefault(config);
        List<ConfigError> errors = new ArrayList<>();
        // The declarations' errors (autonomy limits, executors, then protected globs, in config.yaml
        // order) keep their place after the stages' and tracker's.
        List<ConfigError> declarationErrors = new ArrayList<>();
        TransitionLimits transitionLimits = transitionLimits(config.autonomy(), declarationErrors);
        List<ExecutorDeclaration> executors = ExecutorDeclarations.map(config.executors(), declarationErrors);
        List<ProtectedGlob> protectedGlobs = ProtectedDeclarations.globs(config.protectedGlobs(), declarationErrors);
        List<StageDefinition> stages = new ArrayList<>();
        for (StageEntry entry : entries) {
            String manifest = manifest(entry);
            Optional<StageExit> exit = StageDefinitionMapper.mainLineExit(
                    manifest, entry.name(), entry.dto().exit(), errors);
            stages.add(mapStage(entry, defaultLimit, exit, errors));
        }
        List<StageDefinition> sideStages = new ArrayList<>();
        for (StageEntry entry : sideEntries) {
            String manifest = manifest(entry);
            Optional<StageExit> exit = StageDefinitionMapper.sideExit(
                    manifest, entry.name(), entry.dto().exit(), errors);
            sideStages.add(mapStage(entry, defaultLimit, exit, errors));
        }
        TrackerConfig tracker = TrackerConfigMapper.map(config.tracker(), connections, errors);
        errors.addAll(declarationErrors);
        if (!errors.isEmpty()) {
            return new Result(null, errors);
        }
        PipelineDefinition definition = new PipelineDefinition(
                orEmpty(config.schemaVersion()),
                new AutonomyLimits(defaultLimit),
                stages,
                tracker,
                executors,
                protectedGlobs,
                sideStages,
                transitionLimits);
        return new Result(definition, List.of());
    }

    /**
     * The two transition limits of {@code config.yaml}, each defaulted when absent (FR7 of
     * add-signal-transitions); a declared one below 1 is a located error naming its key.
     */
    private static TransitionLimits transitionLimits(@Nullable AutonomyDto autonomy, List<ConfigError> errors) {
        if (autonomy == null) {
            return TransitionLimits.DEFAULTS;
        }
        TransitionLimits limits = TransitionLimits.resolve(
                declared(autonomy.transitionRuleLimit()), declared(autonomy.transitionTaskLimit()));
        requirePositive("transitionRuleLimit", "transition rule limit", limits.ruleLimit(), errors);
        requirePositive("transitionTaskLimit", "transition task limit", limits.taskLimit(), errors);
        return limits;
    }

    private static void requirePositive(String key, String limit, int value, List<ConfigError> errors) {
        if (value < 1) {
            errors.add(
                    new ConfigError("config.yaml", "autonomy." + key, StageDefinitionMapper.nonPositive(limit, value)));
        }
    }

    private static String manifest(StageEntry entry) {
        return "stages/%s/stage.yaml".formatted(entry.name());
    }

    /** The config attempt-limit default; absent (no {@code autonomy}/limit) maps to 0 (FR7). */
    private static int attemptDefault(ConfigDto config) {
        AutonomyDto autonomy = config.autonomy();
        if (autonomy == null || autonomy.attemptLimit() == null) {
            return 0;
        }
        return autonomy.attemptLimit();
    }

    private static StageDefinition mapStage(
            StageEntry entry, int defaultLimit, Optional<StageExit> exit, List<ConfigError> errors) {
        String manifest = manifest(entry);
        StageDto dto = entry.dto();
        return new StageDefinition(
                entry.name(),
                orEmpty(dto.purpose()),
                StageDefinitionMapper.mapInputs(dto.inputs()),
                StageDefinitionMapper.mapOutputs(dto.outputs()),
                StageDefinitionMapper.mapExecutor(manifest, MechanismFieldErrors.STAGE_BLOCK, dto.executor(), errors),
                orEmpty(dto.instructions()),
                VerifyCheckMapper.mapAll(manifest, dto.verify(), errors),
                StageDefinitionMapper.resolveLimits(defaultLimit, dto.autonomy()),
                StageDefinitionMapper.mapAdvancement(dto.advancement()),
                Boolean.TRUE.equals(dto.allowsProtected()),
                StageDefinitionMapper.mapDecisions(manifest, dto.decisions(), errors),
                StageDefinitionMapper.mapTransitionRules(manifest, dto.on(), errors),
                exit);
    }

    /** A {@code null} wire string becomes blank, so a domain rule (task 4.x) reports it, not an NPE. */
    static String orEmpty(@Nullable String value) {
        return value == null ? "" : value;
    }

    /** A wire limit as the domain holds it: empty when the YAML declares none. */
    static OptionalInt declared(@Nullable Integer value) {
        return value == null ? OptionalInt.empty() : OptionalInt.of(value);
    }

    /**
     * Casts a raw YAML value to the adapter-owned subsection shape, shared by
     * {@link TrackerConfigMapper} and {@link TrackerSeamValidator}: the seam
     * already guaranteed the shape (schema-validated), and a non-{@code Map}
     * (including {@code null}) maps to empty rather than throwing.
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> castSubsection(@Nullable Object raw) {
        return raw instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }
}
