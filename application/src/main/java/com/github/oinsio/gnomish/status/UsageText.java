package com.github.oinsio.gnomish.status;

import com.github.oinsio.gnomish.domain.engine.ModelUsage;
import com.github.oinsio.gnomish.domain.engine.TokenUsage;
import com.github.oinsio.gnomish.domain.engine.UsageFold;
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot;
import java.util.Map;
import java.util.StringJoiner;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * The one text form of a usage snapshot on the line planes (design D9 of
 * fix-untruthful-operator-reports): the canonical task summary ({@link AnchorLog}), the text of
 * {@code gnomish status} and the totals of {@code gnomish usage} name a task's tokens and rounds in
 * these words, so the summary line and the status text of one tip read the same.
 *
 * <p>Tokens by model are one compact entry per model, in model-id order —
 * {@code {model=in/out/cacheWrite/cacheRead, …}} — never a record's own {@code toString}, which
 * would spend the line on repeated field names and print a programming language's notation to a
 * human. A snapshot with no tokens reads {@code unreported}, never zeros: "not measured" and
 * "measured as none" are different facts ({@link TokenUsage}'s own rule). The words for the cost
 * stay with {@link UsageCostWords}; the figures are the one {@link UsageFold}'s.
 *
 * <p>The same form names one agent round's tokens on its closing line ({@link #tokens(Map)}), and
 * one execution's tokens with each model's cost on its own ({@link #usage(Map)}).
 *
 * <p>Implements FR13, D9 of fix-untruthful-operator-reports.
 */
public final class UsageText {

    private UsageText() {}

    /**
     * The snapshot's tokens per model, summed over the roles by the fold.
     *
     * @param snapshot the usage to render; never null
     * @return {@code {a=1/2/3/4, b=…}} in model-id order, or {@code unreported} when it holds none
     */
    public static String tokens(UsageSnapshot snapshot) {
        return tokens(UsageFold.byModel(snapshot));
    }

    /**
     * One round's tokens per model, in the same form as a snapshot's (design D9 of
     * fix-untruthful-operator-reports, as amended): the agent round's closing line names its
     * tokens in these words, so the form is spelled once.
     *
     * @param byModel the tokens keyed by model id; never null, possibly empty
     * @return {@code {a=1/2/3/4, b=…}} in model-id order, or {@code unreported} when it holds none
     */
    public static String tokens(Map<String, TokenUsage> byModel) {
        return perModel(byModel, UsageText::tokenForm);
    }

    /**
     * One execution's usage per model (design D9 of fix-untruthful-operator-reports, as amended
     * again): each model's tokens in the form of {@link #tokens(Map)}, then its cost as {@code $}
     * and {@link UsageCostWords#dollars}, or {@code unpriced} when the executor reported none. Each
     * model is rendered on its own; nothing is summed.
     *
     * @param byModel the usage keyed by model id; never null, possibly empty
     * @return {@code {a=1/2/3/4 $0.0123, b=5/6/7/8 unpriced}} in model-id order, or {@code
     *     unreported} when it holds none
     */
    public static String usage(Map<String, ModelUsage> byModel) {
        return perModel(byModel, usage -> {
            var cost = usage.costUsd();
            return tokenForm(usage.tokens()) + " " + (cost == null ? "unpriced" : "$" + UsageCostWords.dollars(cost));
        });
    }

    private static <V> String perModel(Map<String, V> byModel, Function<V, String> entry) {
        if (byModel.isEmpty()) {
            return "unreported";
        }
        StringJoiner joiner = new StringJoiner(", ", "{", "}");
        new TreeMap<>(byModel).forEach((model, value) -> joiner.add(model + "=" + entry.apply(value)));
        return joiner.toString();
    }

    private static String tokenForm(TokenUsage usage) {
        return usage.input() + "/" + usage.output() + "/" + usage.cacheCreation() + "/" + usage.cacheRead();
    }

    /**
     * The rounds and the tokens of one scope, in the summary line's words.
     *
     * @param snapshot the usage of the scope; never null
     * @return {@code rounds=N, tokens=…}
     */
    public static String roundsAndTokens(UsageSnapshot snapshot) {
        return "rounds=" + snapshot.rounds() + ", tokens=" + tokens(snapshot);
    }

    /**
     * The totals line of a task's text render: its rounds and tokens in the summary's words, then its
     * cost in {@link UsageCostWords}' words.
     *
     * @param totals the task's snapshot; never null
     * @return one line, no trailing newline:
     *     {@code Totals: rounds=N, tokens=…; cost …}
     */
    public static String totals(UsageSnapshot totals) {
        return "Totals: " + roundsAndTokens(totals) + "; cost " + UsageCostWords.cost(totals.cost());
    }
}
