package com.github.oinsio.gnomish.executorcontract;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * How the two written facts of a provider hold become a {@link ProviderHold}, and the rules both the
 * reading and the record judge a value by (design D2 of add-subscription-limit-gate). Neither fact
 * ever fails the read of its result:
 *
 * <ul>
 *   <li>they are read only beside {@link InfrastructureReason#QUOTA} and {@link
 *       InfrastructureReason#CREDIT} and ignored beside any other reason, and on any other status or
 *       class;
 *   <li>a {@code resumeAt} that is not a whole number from 0 to {@link
 *       ProviderHold#MAX_RESUME_AT_SECONDS} reads as absent — {@code 1.0} is whole, {@code 1.5} and
 *       {@code "1"} are not;
 *   <li>a {@code modelScope} that is not an array, or that holds any entry that is no family word
 *       ({@link ProviderHold#FAMILY_PATTERN}), reads as absent as a whole, which covers every model:
 *       dropping one bad entry would narrow the hold and run a round the provider refuses;
 *   <li>a hold whose two facts both read as absent is no detail, and the result carries none.
 * </ul>
 *
 * <p>Here rather than on the record, whose methods the mutation engine cannot redefine (testing.md,
 * JVMTI limit).
 *
 * <p>Implements FR3 of add-subscription-limit-gate.
 */
final class ProviderHoldReading {

    private static final Pattern FAMILY = Pattern.compile(ProviderHold.FAMILY_PATTERN);

    private static final BigDecimal MAX_SECONDS = BigDecimal.valueOf(ProviderHold.MAX_RESUME_AT_SECONDS);

    private ProviderHoldReading() {}

    /** Whether {@code reason} is a provider hold, the only reason a {@link ProviderHold} rides. */
    static boolean isHold(@Nullable InfrastructureReason reason) {
        return reason == InfrastructureReason.QUOTA || reason == InfrastructureReason.CREDIT;
    }

    static boolean usableResumeAt(long seconds) {
        return seconds >= 0 && seconds <= ProviderHold.MAX_RESUME_AT_SECONDS;
    }

    static boolean usableScope(List<String> families) {
        return families.stream().allMatch(family -> FAMILY.matcher(family).matches());
    }

    /**
     * The hold the written fields name, or {@code null} when neither is usable.
     *
     * @param resumeAt the written {@code resumeAt} node, or {@code null} when absent
     * @param modelScope the written {@code modelScope} node, or {@code null} when absent
     */
    static @Nullable ProviderHold read(@Nullable JsonNode resumeAt, @Nullable JsonNode modelScope) {
        Long seconds = seconds(resumeAt);
        List<String> scope = scope(modelScope);
        return seconds == null && scope.isEmpty() ? null : new ProviderHold(seconds, scope);
    }

    private static @Nullable Long seconds(@Nullable JsonNode written) {
        if (written == null || !written.isNumber()) {
            return null;
        }
        BigDecimal value = written.decimalValue();
        if (value.stripTrailingZeros().scale() > 0 || value.signum() < 0 || value.compareTo(MAX_SECONDS) > 0) {
            return null;
        }
        return value.longValueExact();
    }

    private static List<String> scope(@Nullable JsonNode written) {
        if (written == null || !written.isArray()) {
            return List.of();
        }
        List<String> families = new ArrayList<>();
        for (JsonNode entry : written) {
            if (!entry.isTextual() || !FAMILY.matcher(entry.asText()).matches()) {
                return List.of();
            }
            families.add(entry.asText());
        }
        return families;
    }
}
