package com.github.oinsio.gnomish.adapter.agent.claude;

import com.github.oinsio.gnomish.DoNotMutate;
import com.github.oinsio.gnomish.logtext.LogText;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Dispatches one Jackson-bound {@link StreamJsonLine} to its matching {@link
 * AgentEvent} variant by {@code type} (and {@code subtype} for the {@code
 * system} line), or drops it — an unknown {@code type}, an init line whose
 * {@code subtype} is not {@code "init"}, or a known type missing a field its
 * variant requires (e.g. no {@code session_id}) all degrade to "no event",
 * never an exception (FR4, D3). Split out of {@link StreamJsonParser} to keep
 * each file under the project's size cap and to isolate the one piece of real
 * dispatch logic from the line-reading loop around it. A {@code rate_limit_event} line is
 * read by {@link StreamJsonProviderSignals}: kept when its limit rejected the round, skipped at
 * DEBUG otherwise; a result line keeps its {@code is_error} flag, and a result or assistant line
 * its top-level {@code error} category (FR1, FR2, D1 of add-subscription-limit-gate).
 *
 * <p>Implements FR4, D3 of add-agent-executor; FR1, FR2, D1 of add-subscription-limit-gate.
 */
final class StreamJsonEventMapper {

    private static final Logger log = LoggerFactory.getLogger(StreamJsonEventMapper.class);

    /** The subtype prefix the CLI gives every result line of a round it ended on an error or a limit. */
    private static final String ERROR_SUBTYPE_PREFIX = "error_";

    private StreamJsonEventMapper() {}

    // M4 documented exception (see build.gradle's pitest block for the general
    // convention): PIT's EmptyObjectReturnValsMutator mutates only the value
    // handed to `areturn` at the `return skip(wire, "missing type or
    // session_id")` statement, without removing the preceding `invokestatic
    // skip` call — skip()'s logging side effect still fires under the mutant,
    // and skip() always returns Optional.empty() by construction (its own
    // final statement), so the mutant's substituted literal Optional.empty()
    // is byte-for-byte the same value skip() would have returned anyway. No
    // test can observe a difference: both the log line and the return value
    // are identical between mutant and original. A genuinely equivalent
    // mutant, not a coverage gap — the method's other mutations (the guard
    // condition itself, the switch dispatch) are unaffected and killed
    // normally by StreamJsonParserSpec.
    @DoNotMutate
    static Optional<AgentEvent> toEvent(StreamJsonLine wire) {
        String type = wire.type();
        String wireSessionId = wire.session_id();
        if (type == null || wireSessionId == null) {
            return skip(wire, "missing type or session_id");
        }
        // The mint for the whole agent family (design D3 of type-untrusted-text): every text
        // field below is what the agent CLI — a process running the gnome's own product — chose
        // to write, so it becomes untrusted text here, where the line is first recognized.
        UntrustedText sessionId = UntrustedText.agent(wireSessionId);
        return switch (type) {
            case "system" -> toInit(wire, sessionId);
            case "assistant" -> toAssistant(wire, sessionId);
            case "user" -> toUser(wire, sessionId);
            case "result" -> toResult(wire, sessionId);
            case "rate_limit_event" -> StreamJsonProviderSignals.toRateLimitEvent(wire, sessionId);
            default -> skip(wire, "unrecognized type");
        };
    }

    // M4 documented exception, same rationale as toEvent above: the mutated `return skip(...)`
    // swaps an already-empty Optional for an equal literal, the log line intact.
    @DoNotMutate
    private static Optional<AgentEvent> toInit(StreamJsonLine wire, UntrustedText sessionId) {
        String model = wire.model();
        if (!"init".equals(wire.subtype()) || model == null) {
            return skip(wire, "system line without subtype=init or model");
        }
        return present(new AgentEvent.InitEvent(sessionId, UntrustedText.agent(model)));
    }

    private static Optional<AgentEvent> toAssistant(StreamJsonLine wire, UntrustedText sessionId) {
        String model = wire.message() == null ? null : wire.message().model();
        return present(new AgentEvent.AssistantEvent(
                sessionId,
                wire.parent_tool_use_id(),
                model == null ? null : UntrustedText.agent(model),
                contentOf(wire),
                StreamJsonProviderSignals.errorCategoryOf(wire)));
    }

    private static Optional<AgentEvent> toUser(StreamJsonLine wire, UntrustedText sessionId) {
        return present(new AgentEvent.UserEvent(sessionId, wire.parent_tool_use_id(), contentOf(wire)));
    }

    // M4 documented exception, same rationale as toEvent above: the mutated `return skip(...)`
    // swaps an already-empty Optional for an equal literal, the log line intact.
    @DoNotMutate
    private static Optional<AgentEvent> toResult(StreamJsonLine wire, UntrustedText sessionId) {
        if (!isResultEvent(wire)) {
            return skip(wire, "result line without a result field");
        }
        return present(new AgentEvent.ResultEvent(
                sessionId,
                wire.subtype(),
                UntrustedText.agent(resultTextOf(wire)),
                wire.usage(),
                wire.modelUsage(),
                wire.structured_output(),
                Boolean.TRUE.equals(wire.is_error()),
                StreamJsonProviderSignals.errorCategoryOf(wire)));
    }

    /**
     * Whether a result-type line is the round's result event: it carries the result field, or it
     * is a line of a round the CLI ended on an error or a limit ({@code error_max_turns}, {@code
     * error_during_execution}, ...), which by the CLI's contract carries none — the final text
     * exists only on {@code success}. Dropping that line would turn a round that ended on a named
     * subtype into a missing-result infrastructure failure (FR4). A line flagged {@code is_error}
     * is the round's result event too, with or without a text, so its flag reaches the dialect.
     *
     * <p>Implements FR4 of add-agent-executor; FR15 of fix-operator-blockers; FR2 of
     * add-subscription-limit-gate.
     */
    private static boolean isResultEvent(StreamJsonLine wire) {
        String subtype = wire.subtype();
        return wire.result() != null
                || Boolean.TRUE.equals(wire.is_error())
                || (subtype != null && subtype.startsWith(ERROR_SUBTYPE_PREFIX));
    }

    /** The line's result text, empty for a limit-ended round's line that carries none. */
    private static String resultTextOf(StreamJsonLine wire) {
        String result = wire.result();
        return result == null ? "" : result;
    }

    private static List<ContentBlock> contentOf(StreamJsonLine wire) {
        StreamJsonLine.Message message = wire.message();
        List<StreamJsonLine.ContentBlockWire> content = message == null ? null : message.content();
        if (content == null) {
            return List.of();
        }
        return content.stream()
                .map(StreamJsonEventMapper::toContentBlock)
                .flatMap(Optional::stream)
                .toList();
    }

    private static Optional<ContentBlock> toContentBlock(StreamJsonLine.ContentBlockWire block) {
        String type = block.type();
        if (type == null) {
            return Optional.empty();
        }
        return switch (type) {
            case "text" -> toText(block);
            case "tool_use" -> toToolUse(block);
            case "tool_result" -> toToolResult(block);
            default -> Optional.empty();
        };
    }

    private static Optional<ContentBlock> toText(StreamJsonLine.ContentBlockWire block) {
        String text = block.text();
        return text == null ? Optional.empty() : Optional.of(new ContentBlock.Text(text));
    }

    private static Optional<ContentBlock> toToolUse(StreamJsonLine.ContentBlockWire block) {
        String id = block.id();
        String name = block.name();
        if (id == null || name == null) {
            return Optional.empty();
        }
        Map<String, Object> input = block.input() == null ? Map.of() : block.input();
        return Optional.of(new ContentBlock.ToolUse(id, name, input));
    }

    private static Optional<ContentBlock> toToolResult(StreamJsonLine.ContentBlockWire block) {
        String toolUseId = block.tool_use_id();
        if (toolUseId == null) {
            return Optional.empty();
        }
        String content = block.content() == null ? "" : String.valueOf(block.content());
        return Optional.of(new ContentBlock.ToolResult(toolUseId, content));
    }

    private static Optional<AgentEvent> present(AgentEvent event) {
        return Optional.of(event);
    }

    static Optional<AgentEvent> skip(StreamJsonLine wire, String reason) {
        // FR6: the type is the agent's own token, not a value this side chose.
        log.debug("stream-json: skipping line of type '{}' ({})", LogText.forLog(String.valueOf(wire.type())), reason);
        return Optional.empty();
    }
}
