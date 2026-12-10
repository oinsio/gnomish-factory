package com.github.oinsio.gnomish.board;

import com.github.oinsio.gnomish.app.condition.ProviderConditionView;
import java.time.Duration;

/**
 * The values the feed evaluates one ready task against when deciding whether it would claim it
 * now: the backoff shape ({@code base}, {@code cap}) plus the open front against the WIP limit, and
 * the folded view of the provider conditions a held task is skipped by (FR9 of
 * add-subscription-limit-gate).
 * The instant backoff is measured at is not here: it is the board's own observation instant
 * ({@code generatedAt}), so the board cannot report one moment and judge eligibility at another. Resolved once per board invocation by the caller, exactly as
 * the take feed resolves them, and handed whole to {@link BoardModel#build} and
 * {@link EligibilityPolicy#resolve} — the group recurs across both signatures and names one
 * domain concept, which is what earns it a record (design D4, D8 of add-parameter-count-gate).
 *
 * <p>Inert value data compared by content.
 *
 * <p>Implements FR6 of add-parameter-count-gate; FR9 of add-subscription-limit-gate.
 *
 * @param base the backoff base for a single abort; never null
 * @param cap the maximum backoff delay; never null
 * @param openFrontCount the current open-front count ({@code Working} + {@code AwaitingHuman}),
 *     i.e. the size of the fetched {@code listOpen} result
 * @param wipLimit the configured WIP limit; fresh tasks are held once {@code openFrontCount >=
 *     wipLimit}
 * @param conditions the folded view of the open provider conditions, read once per board
 *     invocation; a task held by a condition in force here is skipped by the feed; never null
 */
public record EligibilityInputs(
        Duration base, Duration cap, int openFrontCount, int wipLimit, ProviderConditionView conditions) {}
