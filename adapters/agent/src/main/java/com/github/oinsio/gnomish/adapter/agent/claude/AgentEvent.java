package com.github.oinsio.gnomish.adapter.agent.claude;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * One recognized line of the Claude Code CLI's {@code --output-format
 * stream-json --verbose} protocol (design D3): the {@code system}/{@code init}
 * event, an {@code assistant} or {@code user} message event, or the round's
 * {@code result} event, or a {@code rate_limit_event} whose limit rejected the
 * round. {@link StreamJsonParser} is the only producer of this type — it
 * dispatches a parsed line to the matching variant when {@code type} (and
 * {@code subtype} or status where relevant) matches, and silently drops
 * everything else (unknown types, malformed lines, rate-limit events that
 * rejected nothing) rather than surfacing a catch-all variant (FR4).
 *
 * <p>A sealed hierarchy over one flat "event" record: the four kinds carry
 * disjoint fields (only {@code assistant}/{@code user} carry {@code
 * parentToolUseId}; only {@code result} carries {@code usage}), and later tasks
 * (3.2's result handling, 3.4's trace filtering) read a specific variant, not a
 * lump-sum shape with fields that are only sometimes meaningful.
 *
 * <p>The text fields a gnome's own agent chose — the session id, the model id it
 * reports, and the round's final result — are {@link UntrustedText}, minted by
 * {@link StreamJsonEventMapper} as the line is recognized (design D3, D4 of
 * type-untrusted-text). The wire tokens beside them stay plain: {@code subtype} is a
 * protocol constant the parser switches on, and {@code parentToolUseId} is an id the
 * trace correlates by, never text a reader sees. The provider's typed signals
 * (design D1 of add-subscription-limit-gate) follow the same split: the error
 * category and the limit type are words the CLI wrote, so they are untrusted
 * text; the error flag is a boolean and the reset instant a number.
 *
 * <p>Implements FR4, D3 of add-agent-executor; FR1, FR7 of type-untrusted-text;
 * FR1, FR2, D1 of add-subscription-limit-gate.
 */
public sealed interface AgentEvent {

    /**
     * The {@code system}/{@code init} event that opens a round: the resolved
     * main model, used as the token-mapping fallback (task 3.3, FR5) and the
     * {@code RoundStarted} progress payload (task 3.5, FR7), and the session id,
     * which is the round's continuation key (design D4 of
     * extract-agent-round-runner) and never a progress field (FR6 there).
     *
     * @param sessionId the CLI's session id for this round; never blank
     * @param model the round's main model id; never blank
     */
    record InitEvent(UntrustedText sessionId, UntrustedText model) implements AgentEvent {

        public InitEvent {
            sessionId = AgentEventFields.requireNonBlank(sessionId, "sessionId");
            model = AgentEventFields.requireNonBlank(model, "model");
        }
    }

    /**
     * An {@code assistant} message event: the agent's own turn, carrying text
     * and/or tool-use content blocks. {@code parentToolUseId} distinguishes a
     * top-level call ({@code null}) from one nested inside a subagent round (the
     * nested call's enclosing {@code Task} tool-use id) — task 3.4 filters the
     * tool trace on this field; this task only preserves null-vs-present
     * distinctly, never collapsing an absent field to a sentinel.
     *
     * @param sessionId the CLI's session id for this round; never blank
     * @param parentToolUseId the enclosing top-level tool-use id when this event
     *     belongs to a nested subagent round, or {@code null} for a top-level
     *     event
     * @param model the model that produced this message, or {@code null} when
     *     the message carried none
     * @param content the message's content blocks in wire order; defensively
     *     copied and unmodifiable, possibly empty
     * @param errorCategory the line's top-level {@code error} category ({@code
     *     rate_limit}, {@code billing_error}, ...) when the CLI wrote one as text,
     *     or {@code null}
     */
    record AssistantEvent(
            UntrustedText sessionId,
            @Nullable String parentToolUseId,
            @Nullable UntrustedText model,
            List<ContentBlock> content,
            @Nullable UntrustedText errorCategory)
            implements AgentEvent {

        public AssistantEvent {
            sessionId = AgentEventFields.requireNonBlank(sessionId, "sessionId");
            content = List.copyOf(content);
        }
    }

    /**
     * A {@code user} message event: in stream-json this always carries the tool
     * results answering the prior {@code assistant} event's tool-use blocks
     * (this project's stage prompts never inject a genuine human turn mid-round
     * — the CLI's {@code user} events are exclusively the tool-result channel).
     * {@code parentToolUseId} mirrors {@link AssistantEvent#parentToolUseId()}
     * for the same top-level-vs-nested distinction.
     *
     * @param sessionId the CLI's session id for this round; never blank
     * @param parentToolUseId the enclosing top-level tool-use id when this event
     *     belongs to a nested subagent round, or {@code null} for a top-level
     *     event
     * @param content the message's content blocks in wire order; defensively
     *     copied and unmodifiable, possibly empty
     */
    record UserEvent(UntrustedText sessionId, @Nullable String parentToolUseId, List<ContentBlock> content)
            implements AgentEvent {

        public UserEvent {
            sessionId = AgentEventFields.requireNonBlank(sessionId, "sessionId");
            content = List.copyOf(content);
        }
    }

    /**
     * The round-closing {@code result} event: essential per FR4/D3 — a missing one is an
     * infrastructure failure of the round. {@code usage} and {@code modelUsage} are carried as raw
     * wire data, interpreted by {@link TokenUsageMapper}; {@code modelUsage} is {@code null}, distinct
     * from an empty map, exactly when the wire event omitted the key (older CLIs), the signal the
     * mapper's fallback to the init event's model depends on.
     *
     * @param sessionId the CLI's session id for this round; never blank
     * @param subtype the event's {@code subtype} verbatim, or {@code null} if it carried none
     * @param result the agent's final result text; never null (the CLI may report an empty string)
     * @param usage the raw {@code usage} object, or {@code null} if the event carried none
     * @param modelUsage the raw {@code modelUsage} object, or {@code null} if the key was omitted;
     *     defensively copied and unmodifiable when present
     * @param structuredOutput the {@code structured_output} the CLI validated against the {@code
     *     --json-schema} it was handed, or {@code null} when it reported none; the agent's JSON,
     *     judged and minted only by the dialect's answer step (FR3 of extract-agent-round-runner)
     * @param isError whether the line's top-level {@code is_error} flag is {@code true}, whatever
     *     its subtype — the CLI ends a round an API error terminated with {@code success} and this
     *     flag (FR2 of add-subscription-limit-gate)
     * @param errorCategory the line's top-level {@code error} category when the CLI wrote one as
     *     text, or {@code null}
     */
    record ResultEvent(
            UntrustedText sessionId,
            @Nullable String subtype,
            UntrustedText result,
            @Nullable Map<String, Object> usage,
            @Nullable Map<String, Object> modelUsage,
            @Nullable JsonNode structuredOutput,
            boolean isError,
            @Nullable UntrustedText errorCategory)
            implements AgentEvent {

        public ResultEvent {
            sessionId = AgentEventFields.requireNonBlank(sessionId, "sessionId");
            result = AgentEventFields.requireNonNull(result, "ResultEvent.result");
            usage = AgentEventFields.copyOfPresent(usage);
            modelUsage = AgentEventFields.copyOfPresent(modelUsage);
        }
    }

    /**
     * A {@code rate_limit_event} whose {@code rate_limit_info.status} is {@code rejected}: the
     * provider refused the round on a usage limit (FR1, design D1 of
     * add-subscription-limit-gate). Events of any other status — {@code allowed} on every
     * ordinary round — are not recognized, so a round that merely reported its usage carries
     * none of these.
     *
     * @param sessionId the CLI's session id for this round; never blank
     * @param resetsAt the limit's reset instant in epoch seconds, or {@code null} when the event
     *     carried no usable one (absent, not a whole non-negative number)
     * @param rateLimitType the limit's type ({@code five_hour}, {@code seven_day_opus}, ...) when
     *     the CLI wrote one as text, or {@code null}
     */
    record RateLimitRejectedEvent(
            UntrustedText sessionId,
            @Nullable Long resetsAt,
            @Nullable UntrustedText rateLimitType) implements AgentEvent {

        public RateLimitRejectedEvent {
            sessionId = AgentEventFields.requireNonBlank(sessionId, "sessionId");
        }
    }
}
