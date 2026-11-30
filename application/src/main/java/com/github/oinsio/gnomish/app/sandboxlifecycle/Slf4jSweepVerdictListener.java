package com.github.oinsio.gnomish.app.sandboxlifecycle;

import com.github.oinsio.gnomish.domain.branch.ClaimEpoch;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;

/**
 * The structured SLF4J verdict sink `run`/`take` use (NFR-O4 of add-serve-sandbox-lifecycle):
 * every field of {@link SweepVerdict} on one line, in the identical vocabulary the daemon's
 * ledger later renders (design D6) — "Same vocabulary in daemon and one-shot logs".
 *
 * <p>The line's <em>level</em> follows the verdict's category (FR12 of
 * harden-logging-observability, sandbox-lifecycle "Quiet tick, loud degradation"): a sweep over a
 * healthy factory finds mostly living and young objects, and one INFO each would make every tick
 * of a busy instance a wall of text that hides the one object something went wrong with. So
 * steady-state verdicts are DEBUG, the verdicts that <em>did</em> something are INFO, and a
 * {@link SweepVerdictCategory#SKIPPED_NO_VERDICT} — the sweep failing to reach a verdict at all —
 * is WARN, because it is the one category that leaves work undone.
 *
 * <p>The line names the stamp the verdict judged — the instance and the claim epoch the object was
 * stamped with, beside its role (`sandbox-lifecycle`, "A sweep action names the stamp it judged").
 *
 * <p>Implements FR12 of harden-logging-observability; UX4 of harden-verification-integrity.
 */
public final class Slf4jSweepVerdictListener implements SweepVerdictListener {

    private static final Logger log = LoggerFactory.getLogger("gnomish.sandbox.lifecycle");

    /** How the line spells a stamp field the object does not carry. */
    private static final String NONE = "none";

    @Override
    public void onVerdict(SweepVerdict verdict) {
        // log-contract-exempt: one statement, three levels. Only SKIPPED_NO_VERDICT grades to WARN
        // (see levelOf below), and a catalog head is a property of the *call*, not of the level —
        // prefixing it here would stamp a [GFnnn] code onto the CHECKED_ALIVE and DISPOSED_AGED
        // lines this same statement writes at DEBUG and INFO, which the catalog's operator-plane-
        // only rule forbids. Splitting the statement per level to earn one code would duplicate
        // the field list three ways to satisfy a gate, not to serve an operator. The WARN branch
        // is pinned behaviorally instead, by Slf4jSweepVerdictListenerSpec's level table.
        log.atLevel(levelOf(verdict.category()))
                .log(
                        "sweep {} object={} role={} mode={} instance={} epoch={} task={} reason=\"{}\" age={}",
                        verdict.category(),
                        verdict.objectName(),
                        verdict.role(),
                        verdict.mode(),
                        instanceOf(verdict.stamp()),
                        epochOf(verdict.stamp()),
                        verdict.taskKey(),
                        verdict.reason(),
                        verdict.age());
    }

    /**
     * The stamped instance on the log plane (UX4 of harden-verification-integrity): the label's
     * value leaves its carrier through {@code forLog()}, so a forged label cannot break the line;
     * {@code none} for an object that carries no instance label.
     */
    private static String instanceOf(SweepStamp stamp) {
        UntrustedText instance = stamp.instance();
        return instance == null ? NONE : instance.forLog();
    }

    /** The stamped claim epoch's token; {@code none} for an object that carries no readable epoch. */
    private static String epochOf(SweepStamp stamp) {
        ClaimEpoch epoch = stamp.epoch();
        return epoch == null ? NONE : Long.toString(epoch.token());
    }

    /**
     * The category-to-level grading. Exhaustive over the enum with no {@code default}, so a new
     * category cannot be added without deciding what an operator should do about it.
     */
    private static Level levelOf(SweepVerdictCategory category) {
        return switch (category) {
            case CHECKED_ALIVE, KEPT_UNDER_THRESHOLD -> Level.DEBUG;
            case STOPPED_ORPHAN, DISPOSED_AGED, DISPOSED_RECONSTRUCTIBLE -> Level.INFO;
            case SKIPPED_NO_VERDICT -> Level.WARN;
        };
    }
}
