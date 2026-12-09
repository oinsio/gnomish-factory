package com.github.oinsio.gnomish.app.serve;

import com.github.oinsio.gnomish.app.condition.ProviderCondition;
import com.github.oinsio.gnomish.app.condition.ProviderConditionView;
import com.github.oinsio.gnomish.app.condition.ProviderHoldTexts;
import com.github.oinsio.gnomish.app.condition.UnreadableConditionLog;
import com.github.oinsio.gnomish.logtext.RepeatOccurrence;
import com.github.oinsio.gnomish.logtext.RepeatSuppressor;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import java.util.List;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The daemon's operator lines about provider conditions (NFR-O1, NFR-S1 of
 * add-subscription-limit-gate, design D11; requirements "A hold is reported once per instance" and
 * "A condition only holds"): fed every fresh listing the feed makes ({@link FeedHold#conditions}),
 * it reports edges, never cycles.
 *
 * <ul>
 *   <li>When a condition first holds the daemon — one in force for this factory, whatever its model
 *       scope — one WARN ({@link OperatorEvent#PROVIDER_CONDITION_HOLDS}) naming every condition that
 *       holds, each with every condition task folded into it ({@link ProviderHoldTexts#holding}), so
 *       a duplicate two instances recorded (design D10) is closed by the human with the rest.
 *   <li>While held, nothing at WARN: the line goes through a {@link RepeatSuppressor} keyed by the
 *       daemon, its reason the rendered set of holding conditions, so a repeat is DEBUG and a
 *       changed set — a new condition, a new duplicate, a new reset time — is news and is written
 *       again. A hold that lasts is rolled up once per the suppressor's period at the site's level
 *       ({@link OperatorEvent#PROVIDER_CONDITION_HOLDS_ROLLUP}), with the count of feed reads it
 *       covers: a reader filtering at WARN still sees a week-long hold.
 *   <li>When no condition holds the daemon any longer, one INFO naming how long it was held.
 *   <li>An unreadable condition task: one WARN per task, through {@link UnreadableConditionLog}.
 * </ul>
 *
 * <p>Used on the feed thread only; its state is the suppressor's, which is thread-safe.
 *
 * <p>Implements NFR-O1, NFR-S1 of add-subscription-limit-gate.
 */
final class ProviderHoldLog {

    private static final Logger log = LoggerFactory.getLogger(ProviderHoldLog.class);

    /** The one subject of the hold streak: the daemon this feed belongs to. */
    private static final String KEY = "provider-hold";

    private final RepeatSuppressor suppressor;
    private final ProviderHoldTexts texts;
    private final UnreadableConditionLog unreadable = new UnreadableConditionLog();

    /**
     * @param suppressor the hold line's repeat suppressor, on the feed's clock; never null
     * @param texts the renderer of a holding condition's clause; never null
     */
    ProviderHoldLog(RepeatSuppressor suppressor, ProviderHoldTexts texts) {
        this.suppressor = suppressor;
        this.texts = texts;
    }

    /**
     * Reports what {@code view} changed: the hold's edges and any unreadable condition task not yet
     * named.
     *
     * @param view a fresh listing's folded view; never null
     */
    void observe(ProviderConditionView view) {
        unreadable.report(view);
        List<ProviderCondition> holding = view.inForce();
        if (holding.isEmpty()) {
            suppressor
                    .recovered(KEY)
                    .ifPresent(ended -> log.info(
                            "no provider condition holds this daemon any longer (held for {} over {} feed reads)",
                            ended.outage(),
                            ended.occurrences()));
            return;
        }
        String named = holding.stream().map(texts::holding).collect(Collectors.joining("; "));
        switch (suppressor.failed(KEY, named)) {
            case RepeatOccurrence.First first ->
                log.warn(
                        OperatorEvent.PROVIDER_CONDITION_HOLDS.head()
                                + "held by a provider condition: {}; no round a condition covers starts until it"
                                + " ends, and closing every condition task it names ends it now",
                        first.reason());
            case RepeatOccurrence.Repeat repeat ->
                log.debug("still held by a provider condition ({} feed reads)", repeat.count());
            case RepeatOccurrence.RollUp rollUp ->
                log.warn(
                        OperatorEvent.PROVIDER_CONDITION_HOLDS_ROLLUP.head()
                                + "still held by a provider condition, {} feed reads over {}: {}",
                        rollUp.count(),
                        rollUp.elapsed(),
                        rollUp.reason());
        }
    }
}
