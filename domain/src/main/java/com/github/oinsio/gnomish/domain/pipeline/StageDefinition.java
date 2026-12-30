package com.github.oinsio.gnomish.domain.pipeline;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * One pipeline stage as declared in {@code stages/<name>/stage.yaml} — the
 * machine-readable counterpart of the eight IDEF0/ICOM + Quality Control
 * sections of the stage contract ({@code .claude/rules/stage-description.md}):
 *
 * <ol>
 *   <li>Purpose → {@code purpose}</li>
 *   <li>Input → {@code inputs} (order-preserving)</li>
 *   <li>Output → {@code outputs} (order-preserving)</li>
 *   <li>Control → {@code instructionsRef}</li>
 *   <li>Mechanism → {@code executor} (type + pinned model + opaque settings)</li>
 *   <li>Quality Control → {@code verify} (order-preserving: cheap checks first,
 *       {@code judge} last is the author's ordering, faithfully kept)</li>
 *   <li>Failure &amp; Escalation → {@code limits} (already resolved, FR7)</li>
 *   <li>Advancement → {@code advancement}</li>
 * </ol>
 *
 * <p>The record is inert, immutable data: lists are defensively copied and
 * unmodifiable, and no semantic rule is enforced here — cross-stage and
 * local-sanity validation is the pure validators' concern (design D6, tasks
 * 4.2–4.4), reported as located {@link ConfigError}s, never a throwing
 * constructor.
 *
 * <p>Implements FR2 of load-pipeline-config; FR2 of harden-verification-integrity (the {@code
 * allowsProtected} field); FR1 of add-decision-arbiter (the {@code decisions} field); FR1, FR2 of
 * add-signal-transitions (the {@code transitionRules} and {@code exit} fields).
 *
 * @param name the stage name, unique across the pipeline (uniqueness validated
 *     by task 4.2, not here)
 * @param purpose what the stage transforms and why it exists (§1)
 * @param inputs the artifacts the stage consumes, in declaration order (§2)
 * @param outputs the artifacts the stage produces, in declaration order (§3)
 * @param executor the Mechanism section (§5)
 * @param instructionsRef path of the stage's instructions file, relative to the
 *     {@code .gnomish/} root (§4) — a plain string: the domain never touches
 *     the filesystem (D1); existence is checked by the adapter (FR6, task 6.3)
 * @param verify the ordered Quality Control check list (§6)
 * @param limits the resolved autonomy limits (§7, FR7)
 * @param advancement how the pipeline advances after verification passes (§8)
 * @param allowsProtected whether the stage's work may change a protected path (FR2 of
 *     harden-verification-integrity); that the law then declares a {@code protected:} list is
 *     judged at load, not here
 * @param decisions the stage's arbiter section (FR1 of add-decision-arbiter), or {@code null} when
 *     the manifest declares none: decision rounds then park for a human
 * @param transitionRules the stage's {@code on:} rules in declaration order, empty when it
 *     declares none (FR1 of add-signal-transitions); copied and unmodifiable
 * @param exit the stage's declared {@code exit:}; empty when it declares none, as a main-line
 *     stage does: its exit is then the next stage of the main line (FR2 of
 *     add-signal-transitions); that a side stage declares one and a main-line stage none is judged
 *     at load, not here
 */
public record StageDefinition(
        String name,
        String purpose,
        List<ArtifactInput> inputs,
        List<ArtifactOutput> outputs,
        Executor executor,
        String instructionsRef,
        List<VerifyCheck> verify,
        AutonomyLimits limits,
        AdvancementMode advancement,
        boolean allowsProtected,
        @Nullable DecisionsSection decisions,
        List<TransitionRule> transitionRules,
        Optional<StageExit> exit) {

    public StageDefinition {
        inputs = List.copyOf(inputs);
        outputs = List.copyOf(outputs);
        verify = List.copyOf(verify);
        transitionRules = List.copyOf(transitionRules);
    }

    /** A stage that declares no {@code on:} rules and no {@code exit:} (FR1, FR2 of add-signal-transitions). */
    public StageDefinition(
            String name,
            String purpose,
            List<ArtifactInput> inputs,
            List<ArtifactOutput> outputs,
            Executor executor,
            String instructionsRef,
            List<VerifyCheck> verify,
            AutonomyLimits limits,
            AdvancementMode advancement,
            boolean allowsProtected,
            @Nullable DecisionsSection decisions) {
        this(
                name,
                purpose,
                inputs,
                outputs,
                executor,
                instructionsRef,
                verify,
                limits,
                advancement,
                allowsProtected,
                decisions,
                List.of(),
                Optional.empty());
    }

    /** A stage that does not declare {@code allows-protected} (FR2 of harden-verification-integrity). */
    public StageDefinition(
            String name,
            String purpose,
            List<ArtifactInput> inputs,
            List<ArtifactOutput> outputs,
            Executor executor,
            String instructionsRef,
            List<VerifyCheck> verify,
            AutonomyLimits limits,
            AdvancementMode advancement) {
        this(name, purpose, inputs, outputs, executor, instructionsRef, verify, limits, advancement, false);
    }

    /** A stage that declares no {@code decisions:} section (FR1 of add-decision-arbiter). */
    public StageDefinition(
            String name,
            String purpose,
            List<ArtifactInput> inputs,
            List<ArtifactOutput> outputs,
            Executor executor,
            String instructionsRef,
            List<VerifyCheck> verify,
            AutonomyLimits limits,
            AdvancementMode advancement,
            boolean allowsProtected) {
        this(
                name,
                purpose,
                inputs,
                outputs,
                executor,
                instructionsRef,
                verify,
                limits,
                advancement,
                allowsProtected,
                null);
    }

    /**
     * The Mechanism section (§5): the executor kind, the model pinned in the
     * manifest so any instance reproduces the stage identically — required for
     * every agent executor type ({@code api}, {@code agent-cli}), never left to a
     * CLI default, and optional on a {@code program} stage — opaque executor
     * settings, and the stage's {@link Sandbox} declarations (the "workspace
     * requirements" clause of the Mechanism section — sandbox needs, FR12 of
     * add-sandbox-core). Per Q1/D5a both
     * {@code model} and {@code settings} are carried opaque: the settings map
     * holds plain JDK types (String/Number/Boolean/List/Map, mapped from the
     * YAML tree by the adapter) so the domain stays Jackson-free, and model
     * non-blankness is the FR11 validators' concern (task 4.4), carried here
     * unvalidated.
     *
     * <p>Implements FR2 and carries the FR11 fields of load-pipeline-config;
     * FR12, FR13 of add-sandbox-core (the {@code sandbox} field); FR9, FR10 of
     * define-executor-contract (the {@code name} field, and a {@code model} that a
     * {@code program} stage may leave blank); FR1, FR2 of add-command-executor (the
     * {@code command} field).
     *
     * @param type the executor kind
     * @param model the model pinned for reproducibility (FR11)
     * @param settings opaque executor settings, possibly empty; immutable
     * @param sandbox the stage's sandbox declarations (FR12, FR13 of
     *     add-sandbox-core); never {@code null} — {@link Sandbox#none()} when the
     *     manifest declares no {@code sandbox} block
     * @param name the law name of the executor declaration the stage runs
     *     ({@code executor.name}, FR9 of define-executor-contract), or {@code null}
     *     when the manifest names none; that it names a declared executor, and
     *     that a {@code program} stage names one, is {@code ExecutorReferenceRule}'s
     *     concern, and its grammar was judged at load
     * @param command the command a {@code command} stage runs ({@code executor.command},
     *     FR1, FR2 of add-command-executor), or {@code null} when the manifest declares
     *     none — absent for every other executor type; that a {@code command} stage
     *     declares one, and no other type does, is {@code StageSanityRule}'s concern
     */
    public record Executor(
            ExecutorType type,
            String model,
            Map<String, Object> settings,
            Sandbox sandbox,
            @Nullable String name,
            @Nullable CommandLine command) {

        public Executor {
            settings = Map.copyOf(settings);
        }

        /** A block that declares no command (FR1, FR2 of add-command-executor). */
        public Executor(
                ExecutorType type, String model, Map<String, Object> settings, Sandbox sandbox, @Nullable String name) {
            this(type, model, settings, sandbox, name, null);
        }

        /** A block that names no executor declaration (FR9 of define-executor-contract). */
        public Executor(ExecutorType type, String model, Map<String, Object> settings, Sandbox sandbox) {
            this(type, model, settings, sandbox, null);
        }

        /** A block that declares no {@code sandbox} block (FR12, FR13 of add-sandbox-core). */
        public Executor(ExecutorType type, String model, Map<String, Object> settings) {
            this(type, model, settings, Sandbox.none());
        }

        /**
         * The registry name this block resolves to (design D12 of extract-agent-round-runner): an
         * agent block the reserved {@link BuiltInExecutors#CLAUDE}, a {@code program} block the
         * declaration it names, a {@code command} block the built-in {@link
         * BuiltInExecutors#COMMAND}. An {@code api} block has no executor of its own and takes the
         * agent's name, as the stage dispatch's agent arm serves it; a judge is refused that type
         * at load.
         *
         * <p>Implements FR4, FR14 of extract-agent-round-runner.
         *
         * @return the name the run's registry resolves; never null
         * @throws NullPointerException for a {@code program} block naming no declaration, which
         *     {@code ExecutorReferenceRule} refuses at load
         */
        public String registryName() {
            return switch (type) {
                case AGENT_CLI, API -> BuiltInExecutors.CLAUDE;
                case PROGRAM ->
                    Objects.requireNonNull(name, "a program block names its executor (ExecutorReferenceRule)");
                case COMMAND -> BuiltInExecutors.COMMAND;
            };
        }
    }
}
