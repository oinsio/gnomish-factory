package com.github.oinsio.gnomish.app.port.tracker;

import java.util.regex.Pattern;

/**
 * The key of a condition task: the executor whose provider answered with a hold and the account
 * that executor runs under (design D5 of add-subscription-limit-gate). One key may have several
 * conditions, one per limit: a condition is named by its {@link ConditionIdentity}, the key and a
 * model scope (design D20), and the open condition tasks of one identity are one condition to their
 * readers, which fold them; the port itself never folds, so two condition tasks of one identity are
 * listed as two (design D10).
 *
 * <p>The held fact of a ready task names an identity, not a {@link ConditionRef}: the condition that
 * holds a task is the folded one of its identity, whichever of its condition tasks was written first.
 *
 * <p><b>The condition token grammar.</b> Both components are condition tokens — a letter or digit,
 * then up to 127 letters, digits or {@code . _ @ + -}, no space — and this type is the grammar's one
 * owner ({@link #isToken}): the operator's {@code factory.provider-accounts} setting is graded by it
 * at startup, so an account the factory accepts is an account every adapter can write and read back,
 * and the GitHub adapter holds the record's reason and families to the same grammar. The leading
 * letter or digit keeps a component from opening as a mention ({@code @team}) or a reference ({@code
 * #1}) where a tracker renders it. An executor name ({@code ExecutorName}'s grammar) is always a
 * token.
 *
 * <p>Inert value data compared by content; both components are tokens the factory wrote and an
 * adapter read back, never parsed for anything but equality.
 *
 * <p>Implements FR9, FR12, FR16 of add-subscription-limit-gate.
 *
 * @param executor the registry name of the executor; a condition token
 * @param account the account the executor runs under, {@code default} when the operator named none;
 *     a condition token
 */
public record ConditionKey(String executor, String account) {

    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._@+-]{0,127}");

    public ConditionKey {
        executor = requireToken(executor, "executor");
        account = requireToken(account, "account");
    }

    /**
     * Whether {@code value} is a condition token: the check every reader and writer of a key, and the
     * grader of the operator's accounts, runs, so none of them disagrees with this type's refusal.
     *
     * @param value the candidate; never null
     * @return true when the value matches the condition token grammar
     */
    public static boolean isToken(String value) {
        return TOKEN.matcher(value).matches();
    }

    /** The condition token grammar as a regular expression, for a located error that states it. */
    public static String tokenGrammar() {
        return TOKEN.pattern();
    }

    /**
     * Fails fast on a component outside the grammar, a blank one included: a key with no executor
     * or no account names no condition, and one no adapter can write would be refused only at the
     * write. The message names the component, never the value, which may be tracker text. Kept as an
     * explicit static method rather than inline in the compact constructor: PIT's record filter
     * suppresses all mutations inside a record's canonical constructor, which would silently exempt
     * this validation from the 100% mutation gate.
     */
    private static String requireToken(String value, String component) {
        if (!isToken(value)) {
            throw new IllegalArgumentException(
                    "ConditionKey." + component + " is not a condition token (" + TOKEN.pattern() + ")");
        }
        return value;
    }
}
