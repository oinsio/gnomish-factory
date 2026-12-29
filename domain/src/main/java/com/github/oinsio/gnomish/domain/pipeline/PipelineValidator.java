package com.github.oinsio.gnomish.domain.pipeline;

import java.util.ArrayList;
import java.util.List;

/**
 * The pure validation aggregator (design D6): runs every pure rule over a
 * {@link PipelineDefinition} in one pass and concatenates their located
 * {@link ConfigError}s into a single immutable list, so the author fixes every
 * problem in a single pass rather than one error per run (FR8, UX1). Aggregation
 * never short-circuits on the first failing rule and never throws — validation
 * problems are data (design D3).
 *
 * <p>Concatenation order (deterministic, NFR-R1) follows file granularity,
 * coarsest first, so the author reads problems roughly top-down through the
 * {@code .gnomish/} tree:
 *
 * <ol>
 *   <li>{@link SchemaVersionRule} — {@code config.yaml} tree-wide version (FR9);</li>
 *   <li>{@link TrackerConfigRule} — {@code config.yaml} tracker core keys, i.e.
 *       a positive {@code abort-threshold} (FR17 of add-tracker-port);</li>
 *   <li>{@link StageOrderRule} — {@code pipeline.yaml} order and stage-name
 *       uniqueness (FR3, FR6);</li>
 *   <li>{@link TransitionGraphRule} — the transition graph over the main line and the side
 *       stages: undeclared targets, unreachable stages, stages with no way to the end, cycles of
 *       exits alone (FR3, NFR-P1, UX1 of add-signal-transitions);</li>
 *   <li>{@link ArtifactGraphRule} — output ids unique across the main line and the side
 *       stages, and every internal input produced on every path to its stage unless optional
 *       (FR3, FR4, FR6; FR4 of add-signal-transitions);</li>
 *   <li>{@link StageSanityRule} — per-stage mechanism and check local sanity
 *       (FR11, FR7);</li>
 *   <li>{@link ApiExecutorRule} — per-stage {@code api} executor rejection,
 *       fail-fast before any dialog (FR10, UX2, D6 of add-agent-executor);</li>
 *   <li>{@link StageSignalExecutorRule} — a rule {@code by: stage} on a {@code command} stage, whose
 *       built-in gives no signal (FR1, FR5, UX1 of add-signal-transitions);</li>
 *   <li>{@link ArbiterOptionRule} — a rule {@code by: arbiter} on a stage with no {@code decisions:}
 *       section, and an option text two rules of one stage share (FR1, FR9, UX1 of
 *       add-signal-transitions);</li>
 *   <li>{@link ExecutorReferenceRule} — per-stage {@code executor.name} against the
 *       {@code executors:} declarations (FR9, FR10 of define-executor-contract);</li>
 *   <li>{@link VerdictCheckRule} — per-check {@code scm-status} expected contexts and the
 *       credentialed check's box (FR4, NFR-S1 of migrate-verify-to-executor-contract).</li>
 * </ol>
 *
 * <p>The per-stage rules walk every stage, the main line's then the side list's
 * ({@link PipelineStages#all}, FR2 of add-signal-transitions): a side stage is held to the same
 * per-stage rules as a main-line one. The transition graph rule judges the two lists as one graph.
 * The order and artifact rules see the main line only.
 *
 * <p>No rule here reads the operator's {@code factory.check} configuration: whether a credentialed
 * built-in a check names is connected is the task's precondition, judged once at run assembly
 * (design D18 of migrate-verify-to-executor-contract, "Where a refusal at run assembly goes"), so
 * the former unconfigured-provider rule is gone.
 *
 * <p>Each delegated rule keeps its own internal ordering and reporting contract;
 * this aggregator only concatenates and never re-orders across rules. Every rule
 * runs unconditionally so its contribution is always observable. Scope: only the
 * pure (catalog-free) domain rules run here — I/O-bound adapter checks
 * (file existence, path traversal, structural deserialization) are aggregated
 * into the same {@link ConfigError} list by the loader (design D6, tasks 5–6),
 * not here.
 *
 * <p>Implements FR8 of load-pipeline-config; the {@code TrackerConfigRule} tier
 * additionally implements FR17 of add-tracker-port; the {@code ApiExecutorRule}
 * tier additionally implements FR10, UX2, D6 of add-agent-executor; the {@code ExecutorReferenceRule} tier implements FR9, FR10 of
 * define-executor-contract; the {@code VerdictCheckRule} tier implements FR4, NFR-S1 of
 * migrate-verify-to-executor-contract; the {@code TransitionGraphRule} tier implements FR3, NFR-P1,
 * UX1 of add-signal-transitions; the {@code StageSignalExecutorRule} tier implements FR1, FR5, UX1 of
 * add-signal-transitions; the {@code ArbiterOptionRule} tier implements FR1, FR9, UX1 of
 * add-signal-transitions.
 */
public final class PipelineValidator {

    private PipelineValidator() {}

    /**
     * Runs all pure rules over the model and returns the full, deterministically
     * ordered, immutable list of located {@link ConfigError}s — empty when the
     * model violates no pure rule.
     *
     * <p>Implements FR8 of load-pipeline-config.
     *
     * @param model the typed pipeline model to validate
     * @return every pure-rule error, concatenated in the documented order;
     *     immutable and possibly empty
     */
    public static List<ConfigError> validate(PipelineDefinition model) {
        List<ConfigError> errors = new ArrayList<>();
        errors.addAll(SchemaVersionRule.validate(model.schemaVersion()));
        errors.addAll(TrackerConfigRule.validate(model.tracker()));
        errors.addAll(StageOrderRule.validate(model.stages()));
        errors.addAll(TransitionGraphRule.validate(model));
        errors.addAll(ArtifactGraphRule.validate(model));
        List<StageDefinition> everyStage = PipelineStages.all(model);
        errors.addAll(StageSanityRule.validate(everyStage));
        errors.addAll(ApiExecutorRule.validate(everyStage));
        errors.addAll(StageSignalExecutorRule.validate(everyStage));
        errors.addAll(ArbiterOptionRule.validate(everyStage));
        errors.addAll(ExecutorReferenceRule.validate(model));
        errors.addAll(VerdictCheckRule.validate(model));
        return List.copyOf(errors);
    }
}
