package com.github.oinsio.gnomish.adapter.agent.claude;

import com.github.oinsio.gnomish.adapter.agent.runner.ParsedEvents;
import com.github.oinsio.gnomish.adapter.agent.runner.RoundStatus;
import com.github.oinsio.gnomish.domain.engine.ModelScope;
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * How a Claude round ended, read from its parsed events (FR8 of extract-agent-round-runner; FR1, FR2,
 * design D1 of add-subscription-limit-gate) — the one owner of the dialect's hold reading. In order:
 *
 * <ol>
 *   <li>a rejected rate-limit event is a {@code quota} hold carrying the event's reset instant and
 *       the scope its limit type names ({@link RateLimitScope}); the last such event decides;
 *   <li>otherwise the billing error category ({@value #BILLING_CATEGORY}) on any assistant or result
 *       line is a {@code credit} hold with no reset instant, covering every model;
 *   <li>a stream with no result event is a broken round;
 *   <li>a result line the CLI flagged as an error is a broken round whatever its subtype — the CLI
 *       ends a round an API error terminated with {@code success} and the flag, and its text is
 *       never judged as an answer;
 *   <li>an unflagged result's subtype decides as before: the CLI's turn or budget stop is a limit
 *       stop naming the stop; {@code error_max_structured_output_retries} is completed, its answer
 *       malformed; any other {@code error_*} subtype is broken; anything else is completed.
 * </ol>
 *
 * <p>No time is ever read from text: a hold's reset instant is the event's epoch number or nothing.
 * The exit code is not consulted.
 *
 * <p>Implements FR8 of extract-agent-round-runner; FR1, FR2 of add-subscription-limit-gate.
 */
final class ClaudeRoundStatus {

    /** The result subtype of a round the CLI stopped on its turn limit. */
    static final String MAX_TURNS_SUBTYPE = "error_max_turns";

    /** The result subtype of a round the CLI stopped on its budget limit. */
    static final String MAX_BUDGET_SUBTYPE = "error_max_budget_usd";

    /** The typed error category of a request the provider refused for the account's billing. */
    static final String BILLING_CATEGORY = "billing_error";

    private static final String ERROR_SUBTYPE_PREFIX = "error_";

    private static final UntrustedText BILLING = UntrustedText.agent(BILLING_CATEGORY);

    private ClaudeRoundStatus() {}

    /**
     * The status of the round whose events are {@code events}.
     *
     * @param events the round's parsed events; never null
     * @return the status; never null
     */
    static RoundStatus of(ParsedEvents<AgentEvent> events) {
        AgentEvent.RateLimitRejectedEvent rejected = events.last(AgentEvent.RateLimitRejectedEvent.class);
        if (rejected != null) {
            return quota(rejected);
        }
        if (billed(events)) {
            return new RoundStatus.ProviderHold(
                    InfrastructureReason.CREDIT,
                    null,
                    ModelScope.ALL,
                    UntrustedText.factory("the stream's error category is " + BILLING_CATEGORY));
        }
        AgentEvent.ResultEvent result = events.last(AgentEvent.ResultEvent.class);
        if (result == null) {
            return new RoundStatus.Broken(UntrustedText.factory("stream-json carried no result event"));
        }
        if (result.isError()) {
            return new RoundStatus.Broken(result.result()
                    .headedBy("the CLI flagged its result (subtype " + result.subtype() + ") as an error: "));
        }
        return bySubtype(result.subtype());
    }

    private static RoundStatus quota(AgentEvent.RateLimitRejectedEvent rejected) {
        Long seconds = rejected.resetsAt();
        Instant resetsAt = seconds == null ? null : Instant.ofEpochSecond(seconds);
        UntrustedText type = rejected.rateLimitType();
        UntrustedText detail = type == null
                ? UntrustedText.factory("a rejected rate-limit event naming no limit type")
                : type.headedBy("a rejected rate-limit event of the limit type ");
        return new RoundStatus.ProviderHold(InfrastructureReason.QUOTA, resetsAt, RateLimitScope.of(type), detail);
    }

    /** Whether any assistant or result line carries the billing category. */
    private static boolean billed(ParsedEvents<AgentEvent> events) {
        for (ParsedEvents.Stamped<AgentEvent> stamped : events.stamped()) {
            UntrustedText category = categoryOf(stamped.event());
            if (category != null && category.equals(BILLING)) {
                return true;
            }
        }
        return false;
    }

    private static @Nullable UntrustedText categoryOf(AgentEvent event) {
        return switch (event) {
            case AgentEvent.AssistantEvent assistant -> assistant.errorCategory();
            case AgentEvent.ResultEvent result -> result.errorCategory();
            default -> null;
        };
    }

    private static RoundStatus bySubtype(@Nullable String subtype) {
        if (subtype == null
                || !subtype.startsWith(ERROR_SUBTYPE_PREFIX)
                || subtype.equals(ClaudeAnswer.RETRIES_EXHAUSTED_SUBTYPE)) {
            return new RoundStatus.Completed();
        }
        return switch (subtype) {
            case MAX_TURNS_SUBTYPE -> new RoundStatus.LimitReached("the CLI's turn limit (" + MAX_TURNS_SUBTYPE + ")");
            case MAX_BUDGET_SUBTYPE ->
                new RoundStatus.LimitReached("the CLI's budget limit (" + MAX_BUDGET_SUBTYPE + ")");
            default -> new RoundStatus.Broken(UntrustedText.agent("the CLI ended the round as " + subtype));
        };
    }
}
