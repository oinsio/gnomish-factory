package com.github.oinsio.gnomish.adapter.agent.claude;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The raw Jackson binding of one stream-json line, wire shape verbatim (design
 * D3): every field is optional at this layer because a line's actual shape
 * depends on its (also optional) {@code type}/{@code subtype} — {@link
 * StreamJsonParser} is the only reader of this type, and it is the one that
 * knows which fields a given {@code type} makes meaningful. {@code
 * @JsonIgnoreProperties(ignoreUnknown = true)} on every nested shape (here and
 * in {@link Message}, {@link ContentBlockWire}) is the field half of FR4's
 * tolerance contract; the parser supplies the other half by skipping lines
 * whose {@code type} it does not recognize.
 *
 * <p>Kept private to the package: adapters outside {@code adapter.agent} see
 * only {@link AgentEvent}, never this wire-shaped intermediate.
 *
 * <p>The provider's typed signals (design D1 of add-subscription-limit-gate) are bound beside
 * them: {@code is_error}, the result line's error flag; {@code error}, the top-level error
 * category the CLI writes on a line an API error ended ({@code rate_limit}, {@code
 * billing_error}, ...), bound on every line type because which line carries it is not part of
 * the CLI's contract; and {@code rate_limit_info} of a {@code rate_limit_event} line. The
 * category and the rate-limit fields are bound as raw JSON nodes, so a value of an unexpected
 * shape is read as absent by {@link StreamJsonProviderSignals} instead of failing the whole
 * line; {@code is_error} is bound as a boolean, so an unreadable flag drops its result line and
 * the round reads as broken, never as completed. An {@code is_error} nested in a content block
 * ({@code tool_result}) is a tool's outcome and is not this field.
 *
 * <p>Implements FR4, D3 of add-agent-executor; FR1, FR2, D1 of add-subscription-limit-gate.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record StreamJsonLine(
        @Nullable String type,
        @Nullable String subtype,
        @Nullable String session_id,
        @Nullable String model,
        @Nullable String parent_tool_use_id,
        @Nullable Message message,
        @Nullable String result,
        @Nullable Map<String, Object> usage,
        @Nullable Map<String, Object> modelUsage,
        @Nullable JsonNode structured_output,
        @Nullable Boolean is_error,
        @Nullable JsonNode error,
        @Nullable RateLimitInfo rate_limit_info) {

    /**
     * The {@code rate_limit_info} object of a {@code rate_limit_event} line: the limit's {@code
     * status} ({@code allowed}, {@code rejected}, ...), its reset instant in epoch seconds and its
     * {@code rateLimitType} ({@code five_hour}, {@code seven_day_opus}, ...). Every other key
     * ({@code overageStatus}, {@code unifiedWindows}) is ignored.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record RateLimitInfo(
            @Nullable JsonNode status,
            @Nullable JsonNode resetsAt,
            @Nullable JsonNode rateLimitType) {}

    /**
     * The {@code message} object of an {@code assistant}/{@code user} line:
     * carries the model (assistant only) and the content-block array.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record Message(@Nullable String model, @Nullable List<ContentBlockWire> content) {}

    /**
     * One entry of a message's {@code content} array, wire shape verbatim —
     * {@code text}/{@code tool_use}/{@code tool_result} fields coexist here
     * because Jackson binds the union untyped; {@link StreamJsonParser} narrows
     * by this record's own {@code type} field into the sealed {@link
     * ContentBlock}.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record ContentBlockWire(
            @Nullable String type,
            @Nullable String text,
            @Nullable String id,
            @Nullable String name,
            @Nullable Map<String, Object> input,
            @Nullable String tool_use_id,
            @Nullable Object content) {}
}
