package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.condition.DeclaredExecutors
import com.github.oinsio.gnomish.app.condition.ProviderConditions
import com.github.oinsio.gnomish.app.condition.ProviderHoldRecorder
import com.github.oinsio.gnomish.app.condition.ProviderHoldTexts
import com.github.oinsio.gnomish.app.port.run.ProviderHoldLine
import com.github.oinsio.gnomish.app.port.tracker.ConditionTracker
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import java.time.InstantSource
import java.time.ZoneOffset

/**
 * The provider-hold equipment of a slot built by hand in a spec (design D10 of
 * add-subscription-limit-gate): the factory's accounts with no operator setting, and a recorder over
 * the spec's own tracker and clock, as {@code SlotWiringFactory} builds one over the bound tracker
 * and the slot's clock. Specs whose subject is the recording build their own.
 */
final class ProviderHoldFixture {

    private static final PipelineDefinition NO_STAGES = new PipelineDefinition('1', new AutonomyLimits(3), [])

    /** The factory's accounts when the operator named none: every executor under {@code default}. */
    static final ProviderAccounts ACCOUNTS = ProviderAccounts.graded([:], NO_STAGES)

    private ProviderHoldFixture() {
    }

    /** A recorder of {@code instance} writing to {@code tracker}, stamping with {@code clock}. */
    static ProviderHoldRecorder recorder(ConditionTracker tracker, InstantSource clock,
            InstanceId instance = new InstanceId('fixture', 'abc123')) {
        new ProviderHoldRecorder(conditions(tracker, clock), instance,
                new ProviderHoldTexts(new ProviderHoldLine(ZoneOffset.UTC)))
    }

    /** The owner of the folded view over {@code tracker}, judging with {@code clock}. */
    static ProviderConditions conditions(ConditionTracker tracker, InstantSource clock) {
        new ProviderConditions(tracker, ACCOUNTS, DeclaredExecutors.of(NO_STAGES), clock)
    }
}
