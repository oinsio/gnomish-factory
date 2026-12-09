package com.github.oinsio.gnomish.board.json;

import org.jspecify.annotations.Nullable;

/**
 * A Ready row's resolved eligibility (design D7, {@code EligibilityReason}): either
 * {@code {"eligible": true}}, or {@code {"eligible": false, "reason": "...", "deadline":
 * "..."}} naming the feed's own skip-reason precedence.
 *
 * <p>{@code reason} is one of {@code "inBackoff"}, {@code "finished"}, {@code
 * "held"}, {@code "wipHeld"}, or {@code null} when {@code eligible} is {@code true}.
 * {@code deadline} is the materialized ISO-8601 UTC backoff deadline for {@code
 * "inBackoff"}, and the instant the holding condition's time comes for {@code "held"}
 * (null when it holds until a human closes it); {@code null} for every other case.
 * {@code condition} names the provider condition for {@code "held"} only. A single record with nullable
 * fields is used rather than a polymorphic DTO hierarchy (unlike {@code
 * PositionDto}/{@code OutcomeDto}): there are only three reasons, none carries a
 * payload beyond the shared {@code deadline} field, and a flat shape keeps consumers
 * from needing a discriminated-union parser for this one field.
 *
 * <p>Implements FR2, NFR-O1 of add-board-command; FR9 of add-subscription-limit-gate
 * ({@code "held"} and {@code condition}).
 *
 * @param eligible true when the feed would claim this task now
 * @param reason {@code "inBackoff"} / {@code "finished"} / {@code "held"} / {@code
 *     "wipHeld"}, or {@code null} when {@code eligible} is {@code true}
 * @param deadline the materialized ISO-8601 UTC backoff deadline when {@code reason} is
 *     {@code "inBackoff"}, the holding condition's reset instant when it is {@code "held"};
 *     {@code null} otherwise
 * @param condition the provider condition that holds the row when {@code reason} is
 *     {@code "held"}; {@code null} otherwise
 */
public record EligibilityDto(
        boolean eligible,
        @Nullable String reason,
        @Nullable String deadline,
        @Nullable HeldConditionDto condition) {}
