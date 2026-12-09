package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.app.condition.DeclaredExecutors;
import com.github.oinsio.gnomish.app.condition.ProviderConditions;
import com.github.oinsio.gnomish.app.port.tracker.Tracker;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.domain.pipeline.TrackerConfig;
import java.time.InstantSource;
import java.util.Map;

/**
 * What {@link TrackerWiring#resolveReadOnly} resolves for the standalone read-only commands: the
 * law loaded from {@code --dir}, its {@code tracker} section and the reader built from it.
 *
 * <p>Implements FR10 of add-project-registry; FR9 of add-subscription-limit-gate ({@link
 * #providerConditions}).
 *
 * @param definition the law loaded from {@code --dir}
 * @param trackerConfig its {@code tracker} section
 * @param tracker the read-only tracker built from it
 */
record ReadOnlyTrackerResolution(PipelineDefinition definition, TrackerConfig trackerConfig, Tracker tracker) {

    /**
     * The provider conditions of this reader, judged as a daemon of this factory judges them: against
     * the executors the law declares and the operator's accounts, graded against the same law (FR9,
     * FR12 of add-subscription-limit-gate).
     *
     * @param configuredAccounts the operator's {@code factory.provider-accounts} map; never null
     * @param clock the clock the in-force rule judges by; never null
     * @return the conditions; never null
     * @throws PipelineLoadFailedException when the accounts setting does not grade against the law
     */
    ProviderConditions providerConditions(Map<String, String> configuredAccounts, InstantSource clock) {
        return new ProviderConditions(
                tracker,
                ProviderAccounts.graded(configuredAccounts, definition),
                DeclaredExecutors.of(definition),
                clock);
    }
}
