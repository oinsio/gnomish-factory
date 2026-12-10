package com.github.oinsio.gnomish.app.port.tracker;

import com.github.oinsio.gnomish.domain.engine.ModelScope;

/**
 * The identity of one provider condition (design D20 of add-subscription-limit-gate, "One limit, one
 * condition"): the {@link ConditionKey} of the executor and account it belongs to, and the {@link
 * ModelScope} of the limit. A provider holds an account by several limits at once — a five-hour one
 * over every model, a weekly one over a family — and each is its own condition: the open condition
 * tasks of one identity are one condition to their readers, and tasks of one key with different
 * scopes are different conditions.
 *
 * <p>Read off a {@link ConditionRecord} ({@link ConditionRecord#identity}), which carries both
 * halves; named by the held fact of a task ({@link ConditionTracker#markHeld}, {@link
 * ReadyTask#heldBy}), so a task held by one limit is told apart from one held by another limit of
 * the same account.
 *
 * <p>Inert value data compared by content: two scopes are one when their family lists are equal.
 *
 * <p>Implements FR5, FR8, FR9, FR10, FR11 of add-subscription-limit-gate.
 *
 * @param key the executor and account of the condition; never null
 * @param scope the model families the limit covers; {@link ModelScope#ALL} for every model; never null
 */
public record ConditionIdentity(ConditionKey key, ModelScope scope) {}
