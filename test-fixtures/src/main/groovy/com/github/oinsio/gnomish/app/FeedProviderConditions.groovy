package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.condition.DeclaredExecutors
import com.github.oinsio.gnomish.app.condition.ProviderConditionView
import com.github.oinsio.gnomish.app.condition.ProviderConditions
import com.github.oinsio.gnomish.app.port.tracker.ConditionTracker
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import java.time.Instant
import java.time.InstantSource

/**
 * The provider conditions a feed built by hand in a spec judges its hold by (FR7 of
 * add-subscription-limit-gate): as {@code ServeAssembly} builds them over the served tracker, the
 * startup law and the factory's accounts. Lives in the package of {@link ProviderAccounts}, whose
 * grading is package-private.
 */
final class FeedProviderConditions {

    private FeedProviderConditions() {
    }

    /**
     * Conditions over {@code tracker}, judged against {@code law} and the operator's {@code accounts}
     * setting on {@code clock}.
     */
    static ProviderConditions over(
            ConditionTracker tracker, PipelineDefinition law, Map<String, String> accounts, InstantSource clock) {
        new ProviderConditions(tracker, ProviderAccounts.graded(accounts, law), DeclaredExecutors.of(law), clock)
    }

    /**
     * Conditions over a tracker that lists none: the feed of a spec whose subject is not a provider
     * condition, which then makes no condition read on the spec's own tracker.
     */
    static ProviderConditions none(InstantSource clock = InstantSource.fixed(Instant.EPOCH)) {
        def law = new PipelineDefinition('1', new AutonomyLimits(3), [])
        over([listConditions: { [] }] as ConditionTracker, law, [:], clock)
    }

    /** The folded view of a listing with no open condition: nothing is held by it. */
    static ProviderConditionView emptyView() {
        none().read()
    }
}
