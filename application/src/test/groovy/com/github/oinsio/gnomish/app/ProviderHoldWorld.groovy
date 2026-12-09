package com.github.oinsio.gnomish.app

import static com.github.oinsio.gnomish.app.condition.ConditionFixtures.law

import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTrackerHarness
import com.github.oinsio.gnomish.app.condition.DeclaredExecutors
import com.github.oinsio.gnomish.app.condition.ProviderConditionView
import com.github.oinsio.gnomish.app.condition.ProviderConditions
import com.github.oinsio.gnomish.app.condition.ProviderHoldRecorder
import com.github.oinsio.gnomish.app.condition.ProviderHoldTexts
import com.github.oinsio.gnomish.app.port.run.ProviderHold
import com.github.oinsio.gnomish.app.port.run.ProviderHoldLine
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionReading
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import java.time.ZoneOffset

/**
 * One factory instance of account {@code team-a} over the in-memory tracker, on virtual time: what
 * the provider-hold recording specs drive (design D10 of add-subscription-limit-gate). The recorder is
 * built as {@code SlotWiringFactory} builds it — the owner of the folded view over the tracker, the
 * factory's accounts, the executors its law declares and the clock — over a {@link ConditionTrackerTap}
 * so a spec can read the texts and stop a step.
 */
class ProviderHoldWorld {

    static final Instant NOW = Instant.parse('2026-12-09T12:00:00Z')
    static final InstanceId INSTANCE = new InstanceId('factory-a', 'abc123')
    static final ConditionKey KEY = new ConditionKey('claude', 'team-a')
    /** The all-model condition of {@link #KEY}: the identity a hold of {@code hold()}'s default scope names (D20). */
    static final ConditionIdentity HELD = new ConditionIdentity(KEY, ModelScope.ALL)

    final InMemoryTracker tracker = new InMemoryTracker()
    final InMemoryTrackerHarness harness = new InMemoryTrackerHarness(tracker)
    final ConditionTrackerTap tap = new ConditionTrackerTap(tracker)
    final VirtualClock clock = new VirtualClock(NOW)
    final ProviderConditions conditions
    final ProviderHoldRecorder recorder

    ProviderHoldWorld(Map<String, String> accounts = [claude: 'team-a']) {
        conditions = new ProviderConditions(tap, ProviderAccounts.graded(accounts, law()), DeclaredExecutors.of(law()), clock)
        recorder = new ProviderHoldRecorder(conditions, INSTANCE, new ProviderHoldTexts(new ProviderHoldLine(ZoneOffset.UTC)))
    }

    static ProviderHold hold(Instant resetsAt, ModelScope scope = ModelScope.ALL,
            InfrastructureReason reason = InfrastructureReason.QUOTA) {
        new ProviderHold('claude', reason, resetsAt, scope)
    }

    /** Seeds {@code ref} as a ready task and claims it for this instance. */
    TaskRef claimed(String id) {
        def ref = new TaskRef(id)
        harness.seed(ref, new TaskSnapshot(id, UntrustedText.tracker('title'), UntrustedText.tracker('body')),
                new TrackerTaskState.Ready(), AbortFacts.none())
        tracker.claim(ref, INSTANCE.value())
        ref
    }

    /** The open condition tasks' records as written, in listing order. */
    List<ConditionRecord> records() {
        tracker.listConditions().collect {
            ((ConditionReading.Written) it.reading()).record()
        }
    }

    ProviderConditionView view() {
        conditions.read()
    }
}
