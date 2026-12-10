/**
 * Provider conditions (add-subscription-limit-gate, design D5, D6, D10): the folded view of the open
 * condition tasks and the in-force rule, owned by {@link
 * com.github.oinsio.gnomish.app.condition.ProviderConditions}. This package is the only caller of
 * the tracker port's condition operations ({@code ProviderConditionOwnerSpec}): a component that
 * records, closes or marks a condition, or calls a human on one, lives here.
 *
 * <p>Null-marked (JSpecify): every type usage in this package is non-null by default; nullable
 * ones must carry an explicit {@code @Nullable}.
 */
@NullMarked
package com.github.oinsio.gnomish.app.condition;

import org.jspecify.annotations.NullMarked;
