package com.github.oinsio.gnomish.app.port.run;

import com.github.oinsio.gnomish.domain.engine.ModelScope;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * The one renderer of a provider hold's facts for a human (UX4 of add-subscription-limit-gate): the
 * executor, the reason, the reset time and the models the hold covers, composed by the factory from
 * the typed {@link ProviderHold} and never from the provider's own text. The reset time a human reads
 * is rendered here alone, in the operator's time zone and in UTC; the zone is read once by the
 * composition root and handed in, so no reader of a hold resolves a zone of its own.
 *
 * <p>Two forms of the same sentence live here: the operator's form ({@link #facts}, {@link
 * #runLine}), which names the account the hold is charged to, and the refusal's message ({@link
 * #refusalMessage}), which carries the reset instant in ISO-8601 UTC only, because a refusal is
 * raised where no operator zone is in scope. The take line of a hold is {@code ProviderHoldTexts}',
 * which opens with {@link #facts} too.
 *
 * <p>Implements FR14, UX4 of add-subscription-limit-gate.
 *
 * @param operatorZone the operator's time zone, read once by the composition root; never null
 */
public record ProviderHoldLine(ZoneId operatorZone) {

    private static final DateTimeFormatter WALL = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss");

    /** Rejects a null zone. */
    public ProviderHoldLine {
        Objects.requireNonNull(operatorZone, "operatorZone");
    }

    /**
     * The hold's facts as one clause, under the account the hold is charged to, the reset time in the
     * operator's zone and in UTC: the one wording every text a human reads about a hold opens with —
     * the condition task, the note on a stopped task, the daemon's line, and the lines of {@code take}
     * and {@code run} (UX1, UX4, NFR-O2 of add-subscription-limit-gate).
     *
     * @param hold the hold; never null
     * @param account the account of the hold's executor, as {@code ProviderAccounts} names it; never
     *     blank
     * @return e.g. {@code account 'default': executor 'claude' reported a provider hold (quota) until
     *     2027-01-15 11:00:00 Europe/Moscow (2027-01-15 08:00:00 UTC) on every model}
     */
    public String facts(ProviderHold hold, String account) {
        Instant resetsAt = hold.resetsAt();
        return "account '" + account + "': " + clause(hold, resetsAt == null ? null : resetTime(resetsAt));
    }

    /**
     * The one line {@code gnomish run} prints when a provider hold ends it (FR14, UX4): the hold's
     * facts under the account and what the run left behind. {@code run} has no tracker, so no
     * condition is recorded.
     *
     * @param hold the hold the run ended on; never null
     * @param account the account of the hold's executor; never blank
     * @return the operator's line, with no line terminator
     */
    public String runLine(ProviderHold hold, String account) {
        return "gnomish run stopped: " + facts(hold, account)
                + "; the round is not recorded, no stage attempt is burned, and no condition is recorded";
    }

    /**
     * An instant as the operator reads it: the wall time and the name of the operator's zone, then
     * the wall time in UTC in parentheses.
     *
     * @param at the instant; never null
     * @return e.g. {@code 2027-01-15 11:00:00 Europe/Moscow (2027-01-15 08:00:00 UTC)}
     */
    public String resetTime(Instant at) {
        return WALL.format(at.atZone(operatorZone)) + " " + operatorZone.getId() + " ("
                + WALL.format(at.atZone(ZoneOffset.UTC)) + " UTC)";
    }

    /**
     * The refusal's message: the facts with the reset instant in ISO-8601 UTC, and what the next
     * pickup does. Read by {@link ProviderHoldRefusal} alone.
     */
    static String refusalMessage(ProviderHold hold) {
        Instant resetsAt = hold.resetsAt();
        return clause(hold, resetsAt == null ? null : resetsAt.toString())
                + "; the round is not recorded and is started again at the next pickup";
    }

    /**
     * The message of a round the round gate refused (design D7, D18 of add-subscription-limit-gate):
     * the condition task that holds it, its facts with the reset instant in ISO-8601 UTC, and what the
     * next pickup does. Read by {@link ProviderHoldRefusal} alone.
     */
    static String conditionMessage(ProviderHold hold, String conditionTask) {
        Instant resetsAt = hold.resetsAt();
        return "the provider condition " + conditionTask + " holds the round: "
                + clause(hold, resetsAt == null ? null : resetsAt.toString())
                + "; the round is not started, and is started at a pickup the condition no longer holds";
    }

    /**
     * The models a hold covers, as every text about a hold names them.
     *
     * @param scope the hold's model scope; never null
     * @return {@code every model}, or e.g. {@code the models [opus]}
     */
    public static String models(ModelScope scope) {
        return scope.families().isEmpty() ? "every model" : "the models " + scope.families();
    }

    private static String clause(ProviderHold hold, @Nullable String until) {
        return "executor '" + hold.executor() + "' reported a provider hold ("
                + hold.reason().wire() + ")"
                + (until == null ? " with no reset time" : " until " + until)
                + " on " + models(hold.scope());
    }
}
