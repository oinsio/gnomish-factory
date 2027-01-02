package com.github.oinsio.gnomish.adapter.pipeline;

import com.github.oinsio.gnomish.domain.engine.DecisionScope;
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode;
import com.github.oinsio.gnomish.domain.pipeline.ArtifactInput;
import com.github.oinsio.gnomish.domain.pipeline.ArtifactOutput;
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits;
import com.github.oinsio.gnomish.domain.pipeline.CommandLine;
import com.github.oinsio.gnomish.domain.pipeline.ConfigError;
import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection;
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType;
import com.github.oinsio.gnomish.domain.pipeline.Sandbox;
import com.github.oinsio.gnomish.domain.pipeline.Signal;
import com.github.oinsio.gnomish.domain.pipeline.SignalGrammar;
import com.github.oinsio.gnomish.domain.pipeline.SignalSource;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import com.github.oinsio.gnomish.domain.pipeline.StageExit;
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Maps a stage's inputs, outputs, executor (including its {@code sandbox}
 * block), advancement mode and attempt-limit override into their domain
 * shapes. Extracted from {@link PipelineMapper} for file size; the behavior is
 * unchanged.
 *
 * <p>Implements FR7, FR11, D2, D5a of load-pipeline-config; FR12, FR13 of
 * add-sandbox-core (sandbox mapping); FR9, FR10 of define-executor-contract (the
 * {@code program} type and the executor {@code name}); FR1, FR2 of add-command-executor (the
 * {@code command} type and the executor {@code command}); FR13 of extract-agent-round-runner (the
 * one block mapping, for a stage and a {@code judge} check); FR1 of add-decision-arbiter (the {@code
 * decisions:} section, whose block goes through the same mapping); FR9 of add-decision-arbiter (the
 * section's {@code scope}, parsed and judged here as its one owner); FR1, FR2, FR4, FR7 of
 * add-signal-transitions (the {@code on:} rules and a rule's limit, the {@code exit:}, an input's
 * {@code optional} flag).
 */
final class StageDefinitionMapper {

    /** The manifest key of a stage's exit. */
    private static final String EXIT = "exit";

    private StageDefinitionMapper() {}

    static List<ArtifactInput> mapInputs(@Nullable List<ArtifactInputDto> inputs) {
        if (inputs == null) {
            return List.of();
        }
        List<ArtifactInput> mapped = new ArrayList<>();
        for (ArtifactInputDto input : inputs) {
            mapped.add(
                    switch (input) {
                        case ArtifactInputDto.Source ignored -> new ArtifactInput.Source();
                        case ArtifactInputDto.Internal internal ->
                            new ArtifactInput.Internal(
                                    PipelineMapper.orEmpty(internal.producerOutputId()),
                                    Boolean.TRUE.equals(internal.optional()));
                    });
        }
        return mapped;
    }

    static List<ArtifactOutput> mapOutputs(@Nullable List<ArtifactOutputDto> outputs) {
        if (outputs == null) {
            return List.of();
        }
        List<ArtifactOutput> mapped = new ArrayList<>();
        for (ArtifactOutputDto output : outputs) {
            mapped.add(new ArtifactOutput(PipelineMapper.orEmpty(output.id())));
        }
        return mapped;
    }

    /**
     * A stage's {@code on:} rules in declaration order (FR1 of add-signal-transitions). A rule's own
     * {@code limit} below 1 is a located error at {@code on.<signal>.limit} (FR7); it is resolved
     * against the configured rule limit by {@code TransitionLimits.ruleLimitFor}, never here. Total
     * on a manifest the structural tier refused: a key with no rule and a key that is not a signal name
     * ({@link #declaresMisnamedRule}) map to nothing, an unknown source word is dropped and an absent {@code goto} maps to blank, since those errors are
     * already reported.
     *
     * @return the typed rules; empty when the stage declares none
     */
    static List<TransitionRule> mapTransitionRules(
            String manifest, @Nullable Map<String, @Nullable TransitionRuleDto> on, List<ConfigError> errors) {
        if (on == null) {
            return List.of();
        }
        List<TransitionRule> rules = new ArrayList<>();
        for (Map.Entry<String, @Nullable TransitionRuleDto> entry : on.entrySet()) {
            TransitionRuleDto rule = entry.getValue();
            if (rule == null) {
                continue;
            }
            String signal = entry.getKey();
            Integer limit = rule.limit();
            if (limit != null && limit < 1) {
                errors.add(new ConfigError(
                        manifest, "on.%s.limit".formatted(signal), nonPositive("transition rule limit", limit)));
            }
            if (!SignalGrammar.admits(signal)) {
                continue;
            }
            rules.add(new TransitionRule(
                    new Signal(signal),
                    PipelineMapper.orEmpty(rule.target()),
                    mapSources(rule.by()),
                    PipelineMapper.declared(limit),
                    Optional.ofNullable(rule.option())));
        }
        return rules;
    }

    /**
     * Whether {@code on} declares a rule under a key that is not a signal name. {@link
     * #mapTransitionRules} leaves such a rule out, so the mapped stage lacks a transition its author
     * wrote, and a model holding the stage must not be judged.
     */
    static boolean declaresMisnamedRule(@Nullable Map<String, @Nullable TransitionRuleDto> on) {
        return on != null && !on.keySet().stream().allMatch(SignalGrammar::admits);
    }

    /** The message of a resolved transition limit below 1, naming which limit (FR7 of add-signal-transitions). */
    static String nonPositive(String limit, int value) {
        return "non-positive %s %d; the resolved limit must be at least 1".formatted(limit, value);
    }

    private static Set<SignalSource> mapSources(@Nullable List<String> by) {
        Set<SignalSource> sources = EnumSet.noneOf(SignalSource.class);
        if (by != null) {
            for (String word : by) {
                SignalSource.fromWire(word).ifPresent(sources::add);
            }
        }
        return sources;
    }

    /**
     * The exit of a main-line stage (FR2 of add-signal-transitions): always none, since its exit is
     * the next stage of the main line; a declared {@code exit:} is a located error.
     *
     * @return empty, the main-line stage's declared exit
     */
    static Optional<StageExit> mainLineExit(
            String manifest, String stage, @Nullable String exit, List<ConfigError> errors) {
        if (exit != null) {
            errors.add(new ConfigError(
                    manifest,
                    EXIT,
                    "main-line stage '%s' declares an exit; its exit is the next stage of 'stages' or the end, so remove 'exit' or list the stage under 'side'"
                            .formatted(stage)));
        }
        return Optional.empty();
    }

    /**
     * The exit of a side stage (FR2 of add-signal-transitions), through its one reader {@link
     * StageExit#fromWire}; an absent or blank {@code exit:} is a located error.
     *
     * @return the declared exit; empty when the stage declares none (then reported)
     */
    static Optional<StageExit> sideExit(
            String manifest, String stage, @Nullable String exit, List<ConfigError> errors) {
        if (exit == null || exit.isBlank()) {
            errors.add(new ConfigError(
                    manifest,
                    EXIT,
                    "side stage '%s' declares no exit; declare 'exit: <stage>' or 'exit: end'".formatted(stage)));
            return Optional.empty();
        }
        return Optional.of(StageExit.fromWire(exit));
    }

    /**
     * The one mapping of an executor block (design D12 of extract-agent-round-runner): a stage's
     * {@code executor:} and a {@code judge} check's are the same {@link ExecutorDto}, mapped here
     * and nowhere else, so the block's {@code model} and {@code settings} keys have one reader
     * ({@code ExecutorBlockOwnerSpec} in {@code :bootstrap}). An absent block maps to an {@code api}
     * block with a blank model, which the structural tier has already reported for a stage; a
     * {@code judge} check reports its own absent block ({@link #mapJudgeExecutor}).
     *
     * @param manifest the stage manifest path, stamped into any located error
     * @param where the block's location: {@code executor} for a stage's, {@code
     *     verify[<i>].executor} for a judge check's
     * @param executor the block, or {@code null} when absent
     * @param errors the caller's mutable error accumulator
     * @return the typed block; never null
     */
    static StageDefinition.Executor mapExecutor(
            String manifest, String where, @Nullable ExecutorDto executor, List<ConfigError> errors) {
        if (executor == null) {
            return new StageDefinition.Executor(ExecutorType.API, "", Map.of());
        }
        return new StageDefinition.Executor(
                mapExecutorType(executor.type()),
                PipelineMapper.orEmpty(executor.model()),
                OpaqueSettings.copy(manifest, where + ".settings", executor.settings(), errors),
                mapSandbox(executor.sandbox()),
                executor.name(),
                mapCommand(executor.command()));
    }

    /**
     * The block of {@code judge} check {@code index}, through {@link #mapExecutor} at {@code
     * verify[<index>].executor} (design D12 of extract-agent-round-runner). No judge is defaulted:
     * an absent block is a located error, which discards the definition before any domain rule
     * could report a blank model of a block nobody declared.
     */
    static StageDefinition.Executor mapJudgeExecutor(
            String manifest, int index, @Nullable ExecutorDto executor, List<ConfigError> errors) {
        String where = "verify[%d].executor".formatted(index);
        if (executor == null) {
            errors.add(missing(manifest, where, "; a judge check declares the executor block that judges"));
        }
        return mapExecutor(manifest, where, executor, errors);
    }

    /**
     * A stage's {@code decisions:} section (FR1 of add-decision-arbiter): its block through {@link
     * #mapExecutor} at {@code decisions.executor}, the one mapping a stage's and a judge's go through;
     * an absent block or {@code rulesFile} is a located error, since no arbiter is defaulted; an absent
     * {@code maxDecisions} or {@code scope} takes its default, an unknown scope is a located error (D8).
     *
     * @return the typed section, or {@code null} when the stage declares none
     */
    static @Nullable DecisionsSection mapDecisions(
            String manifest, @Nullable DecisionsDto decisions, List<ConfigError> errors) {
        if (decisions == null) {
            return null;
        }
        if (decisions.executor() == null) {
            errors.add(missing(
                    manifest,
                    DecisionsSection.EXECUTOR,
                    "; a decisions section declares the executor block that decides"));
        }
        String rulesFile = decisions.rulesFile();
        if (rulesFile == null || rulesFile.isBlank()) {
            errors.add(missing(manifest, DecisionsSection.KEY + ".rulesFile", ""));
        }
        Integer cap = decisions.maxDecisions();
        return new DecisionsSection(
                mapExecutor(manifest, DecisionsSection.EXECUTOR, decisions.executor(), errors),
                PipelineMapper.orEmpty(rulesFile),
                cap == null ? DecisionsSection.DEFAULT_MAX_DECISIONS : cap,
                mapScope(manifest, decisions.scope(), errors));
    }

    /** {@code decisions.scope} through its one reader, {@link DecisionScope#fromWire}; absent is the default. */
    private static DecisionScope mapScope(String manifest, @Nullable String raw, List<ConfigError> errors) {
        var scope = DecisionScope.fromWire(raw == null ? DecisionScope.DEFAULT.wire() : raw);
        if (scope.isEmpty()) {
            errors.add(new ConfigError(
                    manifest, DecisionsSection.SCOPE, "unknown scope '%s'; use 'task' or 'stage'".formatted(raw)));
        }
        return scope.orElse(DecisionScope.DEFAULT);
    }

    private static ConfigError missing(String manifest, String where, String why) {
        String suffix = why.isEmpty() ? "" : why + ", as a stage declares its own";
        return new ConfigError(manifest, where, "missing required field '%s'%s".formatted(where, suffix));
    }

    /**
     * Maps the declared {@code executor.command} into a {@link CommandLine}, verbatim (FR1, FR2 of
     * add-command-executor). An absent or blank command maps to {@code null}: a blank one names no
     * command, and its fault is reported once — by the domain rule as a missing command on a
     * {@code command} stage, by {@link BlankMechanismFields} as a forbidden one on any other type.
     */
    private static @Nullable CommandLine mapCommand(@Nullable String command) {
        return command == null || command.isBlank() ? null : new CommandLine(command);
    }

    /**
     * Maps the Mechanism's {@code sandbox} block into the domain {@link Sandbox}
     * (FR12 of add-sandbox-core): {@code null}/absent maps to
     * {@link Sandbox#none()} (no needs), and an absent {@code needs} to an empty
     * list. The tighten-only {@code binding} field is deliberately not
     * carried into the domain — a repo-declared binding is a violation
     * {@code StructuralValidation} already reported (FR14), never a domain value.
     */
    private static Sandbox mapSandbox(@Nullable SandboxDto sandbox) {
        if (sandbox == null) {
            return Sandbox.none();
        }
        List<String> needs = sandbox.needs() == null ? List.of() : List.copyOf(sandbox.needs());
        return new Sandbox(needs);
    }

    /** Total on structurally-valid input (task 5.2 guaranteed a known value); absent maps to API. */
    private static ExecutorType mapExecutorType(@Nullable String type) {
        return switch (type) {
            case "agent-cli" -> ExecutorType.AGENT_CLI;
            case "program" -> ExecutorType.PROGRAM;
            case "command" -> ExecutorType.COMMAND;
            case null, default -> ExecutorType.API;
        };
    }

    /** Total on structurally-valid input (task 5.2 guaranteed a known value); absent maps to AUTO. */
    static AdvancementMode mapAdvancement(@Nullable String advancement) {
        return "manual".equals(advancement) ? AdvancementMode.MANUAL : AdvancementMode.AUTO;
    }

    static AutonomyLimits resolveLimits(int defaultLimit, @Nullable AutonomyDto autonomy) {
        Integer override = autonomy == null ? null : autonomy.attemptLimit();
        return AutonomyLimits.resolve(defaultLimit, override);
    }
}
