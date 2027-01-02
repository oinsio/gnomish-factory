package com.github.oinsio.gnomish.adapter.pipeline;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * One rule of a stage manifest's {@code on:} map, as declared (design D1 of add-signal-transitions):
 * the value under a signal name. Mapped to the domain {@code TransitionRule} by {@link
 * StageDefinitionMapper}, after {@link StructuralValidation} has judged its shape.
 *
 * <p>Wire shape:
 *
 * <pre>{@code
 * on:
 *   needs-revision:
 *     goto: implement
 *     by: [stage, arbiter]       # stage | arbiter | human; arbiter needs the stage's decisions:
 *     limit: 3                   # optional
 *     option: "Send it back"     # required exactly when by lists arbiter
 * }</pre>
 *
 * <p>Every field is nullable at the wire level and {@code by} holds raw words, so a missing field
 * or an unknown source becomes a located structural error rather than a deserialization failure.
 *
 * <p>Implements FR1 of add-signal-transitions.
 *
 * @param target the {@code goto} stage name, or {@code null} when absent
 * @param by the raw source words in declaration order, or {@code null} when absent
 * @param limit the rule's own limit, or {@code null} when absent
 * @param option the text offered to the arbiter, or {@code null} when absent
 */
public record TransitionRuleDto(
        @Nullable @JsonProperty("goto") String target,
        @Nullable List<String> by,
        @Nullable Integer limit,
        @Nullable String option) {}
