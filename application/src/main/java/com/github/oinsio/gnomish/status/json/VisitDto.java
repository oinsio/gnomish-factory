package com.github.oinsio.gnomish.status.json;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/**
 * The JSON contract's {@code currentStage.visit}: the current visit's number and opening, and, at a
 * stage a signal sent the task to, the rule followed and who gave the signal (design D13, D21 of
 * add-signal-transitions). Whether the signal opened this very visit is the {@code opening}'s to say. Additive under contract v1.
 *
 * <p>Implements FR16, UX4 of add-signal-transitions.
 *
 * @param number the visit number, counted from 1 for the task
 * @param opening the word of the event that opened the visit
 * @param rule the rule that sent the task to the stage: present on a {@code signalled} visit and on a
 *     {@code resumed} or {@code decided} one that keeps its reason; omitted otherwise
 * @param source who gave that signal; present exactly when {@code rule} is
 */
public record VisitDto(
        int number,
        String opening,
        @JsonInclude(JsonInclude.Include.NON_NULL) EscalationDto.@Nullable Rule rule,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String source) {}
