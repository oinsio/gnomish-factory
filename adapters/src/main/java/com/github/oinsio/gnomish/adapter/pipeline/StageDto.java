package com.github.oinsio.gnomish.adapter.pipeline;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The {@code stages/<name>/stage.yaml} wire-format DTO (D2): the eight
 * stage-contract sections as declared. The stage {@code name} is not carried
 * here — it comes from the directory name and {@code pipeline.yaml} order (FR3),
 * supplied by the loader (task 6.x). Deserialized by {@link PipelineYaml}, then
 * mapped to the pure domain {@code StageDefinition} (task 5.3).
 *
 * <p>Wire shape:
 *
 * <pre>{@code
 * purpose: "..."
 * inputs:      [ { kind: source }, { kind: internal, producerOutputId: plan-doc } ]
 * outputs:     [ { id: impl-diff } ]
 * executor:    { type: agent-cli, model: ..., settings: { ... } }
 * instructions: stages/implement/instructions.md
 * verify:      [ { type: builtin|command|external|judge, ... } ]
 * autonomy:    { attemptLimit: 5 }   # optional per-stage override
 * advancement: auto                  # auto | manual
 * decisions:                         # optional: the stage's arbiter
 *   executor: { type: agent-cli, model: ... }
 *   rulesFile: stages/implement/decision-rules.md
 *   maxDecisions: 3
 * on:                                # optional: transition rules, keyed by signal name
 *   needs-revision: { goto: implement, by: [stage], limit: 3 }
 * exit: review-plan                  # a side stage's exit: a stage or end
 * }</pre>
 *
 * <p>Every field is nullable at the wire level: missing required fields are
 * carried as {@code null} for the structural-validation step to report (task
 * 5.2, FR5) rather than failing to deserialize. {@code advancement} is a raw
 * string so an unknown value becomes a reported structural error, not a
 * deserialization failure; the domain enum mapping is task 5.3.
 *
 * <p>Implements FR1, FR2, FR4 (DTO shape), D2 of load-pipeline-config; FR2 of
 * harden-verification-integrity ({@code allows-protected}); FR1 of add-decision-arbiter ({@code
 * decisions}); FR1, FR2 of add-signal-transitions ({@code on}, {@code exit}).
 *
 * @param purpose the stage purpose (§1), or {@code null} when omitted
 * @param inputs the input entries in declaration order (§2), or {@code null}
 * @param outputs the output entries in declaration order (§3), or {@code null}
 * @param executor the Mechanism section (§5), or {@code null} when omitted
 * @param instructions the instructions-file path (§4), or {@code null}
 * @param verify the ordered verify entries (§6), or {@code null} when omitted
 * @param autonomy the per-stage autonomy override (§7), or {@code null} when the
 *     stage declares none (the default from {@code config.yaml} then applies)
 * @param advancement the raw advancement mode (§8), or {@code null} when omitted
 * @param allowsProtected the {@code allows-protected} flag, or {@code null} when omitted (FR2 of
 *     harden-verification-integrity)
 * @param decisions the {@code decisions:} section, or {@code null} when the stage declares none (FR1
 *     of add-decision-arbiter)
 * @param on the {@code on:} rules keyed by signal name in declaration order, or {@code null} when
 *     the stage declares none (FR1 of add-signal-transitions); a key with no rule maps to {@code
 *     null}, for the structural tier to report
 * @param exit the raw {@code exit:} word, or {@code null} when the stage declares none (FR2 of
 *     add-signal-transitions)
 */
public record StageDto(
        @Nullable String purpose,
        @Nullable List<ArtifactInputDto> inputs,
        @Nullable List<ArtifactOutputDto> outputs,
        @Nullable ExecutorDto executor,
        @Nullable String instructions,
        @Nullable List<VerifyCheckDto> verify,
        @Nullable AutonomyDto autonomy,
        @Nullable String advancement,
        @Nullable @JsonProperty("allows-protected") Boolean allowsProtected,
        @Nullable DecisionsDto decisions,
        @Nullable Map<String, @Nullable TransitionRuleDto> on,
        @Nullable String exit) {

    /** A manifest that declares no {@code on:} rules and no {@code exit:}. */
    public StageDto(
            @Nullable String purpose,
            @Nullable List<ArtifactInputDto> inputs,
            @Nullable List<ArtifactOutputDto> outputs,
            @Nullable ExecutorDto executor,
            @Nullable String instructions,
            @Nullable List<VerifyCheckDto> verify,
            @Nullable AutonomyDto autonomy,
            @Nullable String advancement,
            @Nullable Boolean allowsProtected,
            @Nullable DecisionsDto decisions) {
        this(
                purpose,
                inputs,
                outputs,
                executor,
                instructions,
                verify,
                autonomy,
                advancement,
                allowsProtected,
                decisions,
                null,
                null);
    }

    /** A manifest that declares no {@code decisions:} section. */
    public StageDto(
            @Nullable String purpose,
            @Nullable List<ArtifactInputDto> inputs,
            @Nullable List<ArtifactOutputDto> outputs,
            @Nullable ExecutorDto executor,
            @Nullable String instructions,
            @Nullable List<VerifyCheckDto> verify,
            @Nullable AutonomyDto autonomy,
            @Nullable String advancement,
            @Nullable Boolean allowsProtected) {
        this(purpose, inputs, outputs, executor, instructions, verify, autonomy, advancement, allowsProtected, null);
    }

    /** A manifest that does not declare {@code allows-protected}. */
    public StageDto(
            @Nullable String purpose,
            @Nullable List<ArtifactInputDto> inputs,
            @Nullable List<ArtifactOutputDto> outputs,
            @Nullable ExecutorDto executor,
            @Nullable String instructions,
            @Nullable List<VerifyCheckDto> verify,
            @Nullable AutonomyDto autonomy,
            @Nullable String advancement) {
        this(purpose, inputs, outputs, executor, instructions, verify, autonomy, advancement, null);
    }
}
