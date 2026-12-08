package com.github.oinsio.gnomish.adapter.agent.claude;

import com.github.oinsio.gnomish.domain.engine.ModelScope;
import com.github.oinsio.gnomish.executorcontract.ProviderHold;
import com.github.oinsio.gnomish.untrustedtext.UntrustedParser;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * The model scope a rejected rate-limit event's limit type names (design D1 of
 * add-subscription-limit-gate): {@code seven_day_<family>} covers {@code <family>}; every other type,
 * and an absent one, covers every model. The type is the CLI's undeclared field, so a word that is no
 * family by the contract's grammar ({@link ProviderHold#FAMILY_PATTERN}) covers every model as well.
 *
 * <p>An {@link UntrustedParser}: the limit type becomes a {@link ModelScope} whose one word is held to
 * the contract's family grammar, so nothing but letters, digits and {@code . _ -} leaves the carrier.
 *
 * <p>Implements FR1 of add-subscription-limit-gate.
 */
@UntrustedParser
final class RateLimitScope {

    /** A limit type naming one model family's weekly limit, the family captured. */
    private static final Pattern FAMILY_LIMIT = Pattern.compile("seven_day_(" + ProviderHold.FAMILY_PATTERN + ")");

    private RateLimitScope() {}

    /**
     * The scope {@code rateLimitType} names.
     *
     * @param rateLimitType the event's limit type, or {@code null} when it carried none
     * @return the family it names, or {@link ModelScope#ALL}; never null
     */
    static ModelScope of(@Nullable UntrustedText rateLimitType) {
        if (rateLimitType == null) {
            return ModelScope.ALL;
        }
        Matcher family = FAMILY_LIMIT.matcher(rateLimitType.forParsing());
        return family.matches() ? new ModelScope(List.of(family.group(1))) : ModelScope.ALL;
    }
}
