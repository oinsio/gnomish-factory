package com.github.oinsio.gnomish.executorcontract;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * The arithmetic of {@link Usage#plus}: the sum of two contract usages (design D14 of
 * add-decision-arbiter). {@link Usage#absent()} is the identity; otherwise each model's four counts
 * are added, a model only one side reports is kept as it is, the tools are appended, the wall time
 * and each model's cost are added where both report one and kept where one does, and the weaker
 * provenance of the two is kept. A class, not a method body of the records: the mutation engine
 * cannot redefine a record's methods (testing.md, JVMTI limit), and this is where the sum decides.
 *
 * <p>Implements FR12 of add-decision-arbiter.
 */
final class UsageSum {

    private UsageSum() {}

    static Usage of(Usage left, Usage right) {
        if (right.equals(Usage.absent())) {
            return left;
        }
        if (left.equals(Usage.absent())) {
            return right;
        }
        Map<String, ModelUsage> models = new HashMap<>(left.models());
        right.models().forEach((model, usage) -> models.merge(model, usage, UsageSum::model));
        List<ToolUsage> tools = new ArrayList<>(left.tools());
        tools.addAll(right.tools());
        UsageProvenance weaker = left.provenance() == UsageProvenance.REPORTED ? right.provenance() : left.provenance();
        return new Usage(weaker, wall(left.wallMillis(), right.wallMillis()), models, tools);
    }

    private static ModelUsage model(ModelUsage left, ModelUsage right) {
        return new ModelUsage(
                left.input() + right.input(),
                left.output() + right.output(),
                left.cacheCreation() + right.cacheCreation(),
                left.cacheRead() + right.cacheRead(),
                cost(left.costUsd(), right.costUsd()));
    }

    private static @Nullable Long wall(@Nullable Long left, @Nullable Long right) {
        if (left == null) {
            return right;
        }
        return right == null ? left : left + right;
    }

    private static @Nullable BigDecimal cost(@Nullable BigDecimal left, @Nullable BigDecimal right) {
        if (left == null) {
            return right;
        }
        return right == null ? left : left.add(right);
    }
}
