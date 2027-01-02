package com.github.oinsio.gnomish.domain.pipeline;

import com.github.oinsio.gnomish.DoNotMutate;
import com.github.oinsio.gnomish.domain.verification.ProtectedGlob;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The typed, immutable model of a target project's {@code .gnomish/} pipeline —
 * the payload of {@link LoadOutcome.Loaded}: the tree-wide schema version
 * declared in {@code config.yaml}, the pipeline-wide autonomy defaults from
 * {@code config.yaml}, the stages in exactly the {@code pipeline.yaml}
 * declaration order (design D4: order is declared, never derived from the
 * artifact DAG), and the optional {@code tracker} core config (FR17 of
 * add-tracker-port).
 *
 * <p>The record is inert, immutable data: the stage list is defensively copied
 * and unmodifiable, and no semantic rule is enforced here — schema-version
 * support (FR9, task 4.1) and non-empty/unique stage order (FR3, task 4.2) are
 * the pure validators' concern (design D6), reported as located
 * {@link ConfigError}s; a throwing constructor would destroy an invalid value
 * before a validator could see and report it.
 *
 * <p>Implements FR1 of load-pipeline-config; FR17 of add-tracker-port (the
 * {@code tracker} field); FR9 of define-executor-contract (the {@code executors} field); FR2 of
 * harden-verification-integrity (the {@code protectedGlobs} field); FR2 of add-signal-transitions
 * (the {@code sideStages} field); FR7 of add-signal-transitions (the {@code transitionLimits} field).
 *
 * @param schemaVersion the version declared in {@code config.yaml} for the
 *     whole {@code .gnomish/} tree (FR9); supported-ness validated by task
 *     4.1, not here
 * @param defaultLimits the pipeline-wide autonomy defaults from
 *     {@code config.yaml} — the base of the FR7 default+override resolution;
 *     each stage's own {@link StageDefinition#limits()} is already resolved
 * @param stages the stages in exactly the {@code pipeline.yaml} declaration
 *     order (FR3); non-emptiness and name uniqueness validated by task 4.2,
 *     not here
 * @param tracker the core {@code tracker} section config, or {@code null}
 *     when {@code config.yaml} declares no {@code tracker} section at all
 *     (FR17 of add-tracker-port)
 * @param executors the {@code executors:} declarations of {@code config.yaml}, in declaration
 *     order; empty when the section is absent (FR9 of define-executor-contract); that every
 *     stage's {@code executor.name} names one of them is {@code ExecutorReferenceRule}'s concern
 * @param protectedGlobs the {@code protected:} globs of {@code config.yaml}, in declaration order;
 *     empty when the law declares none (FR2 of harden-verification-integrity); each one read by
 *     the factory's one glob grammar ({@link ProtectedGlob#parse}, design D8), so the model cannot
 *     hold a glob the grammar refused; the law-tree refusal is judged at load, not here
 * @param sideStages the stages of {@code pipeline.yaml}'s {@code side:} list, in declaration order,
 *     entered by a transition rule or by the exit of another side stage, never by the pass of a
 *     main-line stage; empty when the law declares none (FR2 of add-signal-transitions); that no name stands in both lists is
 *     judged at load, not here
 * @param transitionLimits the rule and task limits of {@code config.yaml}'s {@code autonomy}
 *     block, each defaulted when absent (FR7 of add-signal-transitions); a rule's own limit is
 *     resolved against them by {@link TransitionLimits#ruleLimitFor}; that each is at least 1 is
 *     judged at load, not here
 */
public record PipelineDefinition(
        String schemaVersion,
        AutonomyLimits defaultLimits,
        List<StageDefinition> stages,
        @Nullable TrackerConfig tracker,
        List<ExecutorDeclaration> executors,
        List<ProtectedGlob> protectedGlobs,
        List<StageDefinition> sideStages,
        TransitionLimits transitionLimits) {

    public PipelineDefinition {
        stages = List.copyOf(stages);
        executors = List.copyOf(executors);
        protectedGlobs = List.copyOf(protectedGlobs);
        sideStages = List.copyOf(sideStages);
    }

    /**
     * Convenience constructor for callers whose law configures no transition limit, with {@link
     * #transitionLimits()} defaulting to {@link TransitionLimits#DEFAULTS}.
     *
     * <p>Implements FR7 of add-signal-transitions.
     */
    public PipelineDefinition(
            String schemaVersion,
            AutonomyLimits defaultLimits,
            List<StageDefinition> stages,
            @Nullable TrackerConfig tracker,
            List<ExecutorDeclaration> executors,
            List<ProtectedGlob> protectedGlobs,
            List<StageDefinition> sideStages) {
        this(
                schemaVersion,
                defaultLimits,
                stages,
                tracker,
                executors,
                protectedGlobs,
                sideStages,
                TransitionLimits.DEFAULTS);
    }

    /**
     * Convenience constructor for callers whose law declares no {@code side:} list, with {@link
     * #sideStages()} defaulting to empty.
     *
     * <p>Implements FR2 of add-signal-transitions.
     */
    public PipelineDefinition(
            String schemaVersion,
            AutonomyLimits defaultLimits,
            List<StageDefinition> stages,
            @Nullable TrackerConfig tracker,
            List<ExecutorDeclaration> executors,
            List<ProtectedGlob> protectedGlobs) {
        this(schemaVersion, defaultLimits, stages, tracker, executors, protectedGlobs, List.of());
    }

    /**
     * Convenience constructor for callers whose law declares no {@code protected:} list, with
     * {@link #protectedGlobs()} defaulting to empty.
     *
     * <p>Implements FR2 of harden-verification-integrity.
     */
    public PipelineDefinition(
            String schemaVersion,
            AutonomyLimits defaultLimits,
            List<StageDefinition> stages,
            @Nullable TrackerConfig tracker,
            List<ExecutorDeclaration> executors) {
        this(schemaVersion, defaultLimits, stages, tracker, executors, List.of());
    }

    /**
     * Convenience constructor for callers that declare no {@code executors:} section — every call
     * site predating define-executor-contract keeps compiling unchanged, with {@link #executors()}
     * defaulting to empty.
     *
     * <p>Implements FR9 of define-executor-contract.
     */
    public PipelineDefinition(
            String schemaVersion,
            AutonomyLimits defaultLimits,
            List<StageDefinition> stages,
            @Nullable TrackerConfig tracker) {
        this(schemaVersion, defaultLimits, stages, tracker, List.of());
    }

    /**
     * Convenience constructor for callers that never declare a {@code tracker}
     * section — every call site predating add-tracker-port keeps compiling
     * unchanged, with {@link #tracker()} defaulting to {@code null}.
     *
     * <p>Implements FR17 of add-tracker-port.
     */
    public PipelineDefinition(String schemaVersion, AutonomyLimits defaultLimits, List<StageDefinition> stages) {
        this(schemaVersion, defaultLimits, stages, null);
    }

    /**
     * Looks {@code stageName} up on the main line, {@link #stages()}, then among the {@link
     * #sideStages()}, returning it or {@code null} when the pipeline declares no stage with that
     * name. The single lookup shared by every caller that needs to resolve a stage name back to its
     * {@link StageDefinition}: a rule's target and a recorded position may name a side stage (FR2 of
     * add-signal-transitions).
     *
     * <p>PIT M4 documented exception (build.gradle has the full rationale):
     * {@code @DoNotMutate} because PIT's Gregor engine crashes its own minion JVM on this method's
     * NULL_RETURNS mutant — deterministic RUN_ERROR with zero tests observed, not a real test gap —
     * the same JDK 17+ JVMTI RedefineClasses restriction on record classes as the annotated methods
     * of Decision/Finding/ExecutorUsage (hcoles/pitest#1285, not fixable via PIT config). The
     * suppressed loop logic stays behaviorally covered by the Engine stage-resolution specs, which
     * killed this method's sibling NegateConditionals mutant.
     */
    @DoNotMutate
    public @Nullable StageDefinition findStage(String stageName) {
        for (StageDefinition stage : PipelineStages.all(this)) {
            if (stage.name().equals(stageName)) {
                return stage;
            }
        }
        return null;
    }
}
