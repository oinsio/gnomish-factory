package com.github.oinsio.gnomish.app.condition;

import com.github.oinsio.gnomish.app.port.tracker.ConditionRef;
import com.github.oinsio.gnomish.operatorevent.OperatorEvent;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The one operator line for a condition task whose record cannot be read (NFR-S1 of
 * add-subscription-limit-gate, requirement "A condition only holds"; design D11): such a task holds
 * nothing ({@link ProviderConditionView#unreadable()}), and the adapters log nothing for it, so the
 * core says so here — one WARN per condition task per instance, the first time a listing shows it.
 * A listing that still shows it writes nothing more; one that no longer does forgets it, so a task
 * that becomes unreadable again is named again.
 *
 * <p>The line names the condition task by its adapter-minted reference only; no text of the
 * record reaches it. A latch, not a {@code RepeatSuppressor}: the record stays unreadable until a
 * human acts, so a periodic reminder would only repeat the one line the requirement promises.
 *
 * <p>Thread-safe: the set of named tasks is concurrent, so two readers of one instance name a task
 * once between them. Its state lives as long as its holder: the feed keeps one for the daemon, a
 * bare {@code take} builds one per run.
 *
 * <p>Implements NFR-S1 of add-subscription-limit-gate.
 */
public final class UnreadableConditionLog {

    private static final Logger log = LoggerFactory.getLogger(UnreadableConditionLog.class);

    private final Set<ConditionRef> named = ConcurrentHashMap.newKeySet();

    /**
     * Names every unreadable condition task of {@code view} this instance has not named yet, and
     * forgets the ones the view no longer shows.
     *
     * @param view a fresh listing's folded view; never null
     */
    public void report(ProviderConditionView view) {
        named.retainAll(view.unreadable());
        for (ConditionRef ref : view.unreadable()) {
            if (named.add(ref)) {
                log.warn(
                        OperatorEvent.PROVIDER_CONDITION_UNREADABLE.head()
                                + "provider condition task {} has a record that cannot be read: it holds nothing;"
                                + " correct its record or close it",
                        ref.id());
            }
        }
    }
}
