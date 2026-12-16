package com.github.oinsio.gnomish.domain.engine;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

/**
 * The inverse of the fold, reached only through {@link UsageFold#since}: what a later snapshot of
 * one task holds beyond an earlier one (design D2 of fix-untruthful-operator-reports). It lives in
 * a file of its own because the fold's file is at its size cap; it adds nothing, so no sum leaves
 * {@link UsageFold}.
 *
 * <p>The later snapshot must extend the earlier: no fewer rounds, no smaller count of any token
 * kind of any role and model (priced or unpriced), no smaller priced sum, no completeness regained,
 * and no usage beyond the earlier without a round beyond it. Anything else is a broken record and
 * is refused, never a pickup of negative cost (NFR-R2). The difference's cost is complete when the
 * later cost is, or when no round lies between: once a cost is incomplete it stays so, and a
 * difference cannot tell whether its own rounds made it so, so it claims completeness only when it
 * holds nothing. A zero difference of a model is dropped, as the fold adds no zero-valued entry.
 *
 * <p>Implements FR5, NFR-R2 of fix-untruthful-operator-reports.
 */
final class UsageDifference {

    private UsageDifference() {}

    static UsageSnapshot since(UsageSnapshot before, UsageSnapshot after) {
        int rounds = after.rounds() - before.rounds();
        if (rounds < 0) {
            throw refused("it has " + after.rounds() + " rounds, fewer than " + before.rounds());
        }
        var priced = after.cost().priced().subtract(before.cost().priced());
        if (priced.signum() < 0) {
            throw refused("its priced sum is smaller");
        }
        if (after.cost().complete() && !before.cost().complete()) {
            throw refused("its cost regained completeness");
        }
        var byRole = less(after.byRole(), before.byRole(), "tokens");
        var unpriced = less(after.cost().unpricedTokens(), before.cost().unpricedTokens(), "unpriced tokens");
        if (rounds == 0 && !(byRole.isEmpty() && unpriced.isEmpty() && priced.signum() == 0)) {
            throw refused("it holds usage beyond the earlier snapshot without a round");
        }
        boolean complete = after.cost().complete() || rounds == 0;
        return new UsageSnapshot(byRole, new UsageCost(priced, unpriced, complete), rounds, after.through());
    }

    private static Map<ExecutorRole, Map<String, TokenUsage>> less(
            Map<ExecutorRole, Map<String, TokenUsage>> after,
            Map<ExecutorRole, Map<String, TokenUsage>> before,
            String what) {
        var difference = new EnumMap<ExecutorRole, Map<String, TokenUsage>>(ExecutorRole.class);
        after.forEach((role, models) -> difference.put(role, new HashMap<>(models)));
        before.forEach((role, models) -> models.forEach((model, earlier) -> {
            Map<String, TokenUsage> later = difference.getOrDefault(role, Map.of());
            TokenUsage tokens = later.get(model);
            if (tokens == null) {
                throw refused("its " + what + " of " + role + " name no model '" + model + "'");
            }
            TokenUsage beyond = less(tokens, earlier, what + " of " + role + " '" + model + "'");
            if (UsageFold.count(beyond) == 0) {
                later.remove(model);
            } else {
                later.put(model, beyond);
            }
        }));
        difference.values().removeIf(Map::isEmpty);
        return difference;
    }

    private static TokenUsage less(TokenUsage later, TokenUsage earlier, String what) {
        long input = later.input() - earlier.input();
        long output = later.output() - earlier.output();
        long cacheCreation = later.cacheCreation() - earlier.cacheCreation();
        long cacheRead = later.cacheRead() - earlier.cacheRead();
        if (input < 0 || output < 0 || cacheCreation < 0 || cacheRead < 0) {
            throw refused("its " + what + " are smaller");
        }
        return new TokenUsage(input, output, cacheCreation, cacheRead);
    }

    private static IllegalArgumentException refused(String reason) {
        return new IllegalArgumentException(
                "UsageFold.since: the later snapshot does not extend the earlier: " + reason);
    }
}
