package com.github.oinsio.gnomish.board;

import com.github.oinsio.gnomish.FactoryProperties;
import com.github.oinsio.gnomish.app.condition.ProviderConditions;
import com.github.oinsio.gnomish.app.port.tracker.OpenTask;
import com.github.oinsio.gnomish.app.port.tracker.ReadyTask;
import com.github.oinsio.gnomish.app.port.tracker.Tracker;
import com.github.oinsio.gnomish.domain.pipeline.TrackerConfig;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;

/**
 * The board's fetch+build composition (design D7 of add-dashboard-page): one {@link
 * Tracker#listReady(int)} call, one {@link Tracker#listOpen()} call, the backoff/WIP parameter
 * resolution ({@code trackerProperties.abortBackoffBase()}/{@code abortBackoffCap()}, {@code
 * trackerConfig.wipLimit()}), one read of the provider conditions a held task is skipped by (FR9
 * of add-subscription-limit-gate: the board judges a held task by the feed's own predicate), and the
 * {@link BoardModel#build} invocation — extracted out of
 * {@code BoardCommand} so both it and the dashboard's board section (task 4.x) call the same
 * in-process composition rather than shelling out or reimplementing it (rejected alternatives in
 * D7). Never touches {@code System.out} or CLI argument types, so it stays usable from any caller
 * that already has a resolved {@link Tracker}, {@link TrackerConfig}, and {@link
 * FactoryProperties.Tracker}.
 *
 * <p>Implements FR5 of add-dashboard-page; FR9 of add-subscription-limit-gate.
 */
public final class BoardComposition {

    private BoardComposition() {}

    /**
     * Fetches one {@code listReady}/{@code listOpen} pair and builds the {@link BoardModel} from
     * them, exactly as {@code gnomish board} does.
     *
     * @param tracker the resolved tracker to read from; never null
     * @param trackerConfig the project's validated {@code tracker} section, supplying {@code
     *     wipLimit()}; never null
     * @param trackerProperties the factory-wide backoff settings, supplying {@code
     *     abortBackoffBase()}/{@code abortBackoffCap()}; never null
     * @param clock the clock to take the observation instant from; never null
     * @param readyLimit the {@code listReady} window size; the caller's own concept (the board CLI's
     *     {@code --limit}, or a caller-chosen default) — also used to compute {@code truncated}
     * @param conditions the provider conditions of the same tracker, over the law and the factory's
     *     accounts, read once; never null
     * @return the assembled board model
     */
    public static BoardModel compose(
            Tracker tracker,
            TrackerConfig trackerConfig,
            FactoryProperties.Tracker trackerProperties,
            InstantSource clock,
            int readyLimit,
            ProviderConditions conditions) {
        List<ReadyTask> ready = tracker.listReady(readyLimit);
        List<OpenTask> open = tracker.listOpen();
        boolean truncated = ready.size() == readyLimit;
        Instant now = clock.instant();
        return BoardModel.build(
                ready,
                open,
                truncated,
                now,
                new EligibilityInputs(
                        trackerProperties.abortBackoffBase(),
                        trackerProperties.abortBackoffCap(),
                        open.size(),
                        trackerConfig.wipLimit(),
                        conditions.read()));
    }
}
