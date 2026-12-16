package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTrackerHarness
import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.git.TaskWorktreeGit
import com.github.oinsio.gnomish.app.port.pipeline.PipelineSource
import com.github.oinsio.gnomish.app.port.run.ProviderHold
import com.github.oinsio.gnomish.app.port.run.ProviderHoldLine
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionReading
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.Sleeper
import com.github.oinsio.gnomish.domain.pipeline.TrackerConfig
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.status.PickupHolder
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import spock.lang.Specification

/**
 * The provider-hold recorder a {@link SlotWiringFactory} builds into a slot (design D10 of
 * add-subscription-limit-gate): it writes to the bound tracker the slot claims through, under the
 * factory's own account for the executor, as the bound instance, stamped by the slot assembly's
 * clock. A recorder built over any other tracker, account, instance or clock writes another record:
 * red.
 */
class SlotWiringProviderHoldsSpec extends Specification implements RunChainFakes {

    def "FR5: the slot's recorder writes the bound account's condition to the bound tracker on the slot's clock"() {
        given:
        def start = Instant.parse('2026-03-04T05:06:07Z')
        RunAssembly assembly
        assembly = Stub(RunAssembly) {
            timeEquipment() >> VirtualTimeEquipment.on(new VirtualClock(start))
            withExtraListener(_) >> { assembly }
            withPipelineSource(_) >> { assembly }
        }
        def tracker = new InMemoryTracker()
        def config = new TrackerConfig('github', 5)
        def bound = new BoundTracker(pipeline(), DEFAULT_TRUSTED_BASE, config, Stub(TrackerAdapterFactory), tracker,
                INSTANCE, ProviderAccounts.graded([claude: 'team-a'], pipeline()))
        def git = new TaskGit(Stub(TaskStoreGit), Stub(TaskBranchGit), Stub(TaskWorktreeGit), new ClaimEpochBook())
        def heartbeat = TakeHeartbeat.forRun(tracker, config, VirtualTimeEquipment.on(FIXED_CLOCK, { Duration d -> } as Sleeper))
        def wiring = new SlotWiringFactory(assembly, RegisteredCloneFixture.provider(CLONE), 'taskId',
                ContainerTakeSupportFixture.hostOnly(), Stub(PipelineSource), new ProviderHoldLine(ZoneOffset.UTC), new PickupHolder())
                .slotWiring(bound, git, heartbeat)

        and: 'a task the slot claimed'
        def ref = new TaskRef('github:o/r#9')
        new InMemoryTrackerHarness(tracker).seed(ref, new TaskSnapshot(ref.id(), UntrustedText.tracker('t'),
                UntrustedText.tracker('b')), new TrackerTaskState.Ready(), AbortFacts.none())
        tracker.claim(ref, INSTANCE.value())

        when:
        wiring.providerHolds().record(ref,
                new ProviderHold('claude', InfrastructureReason.QUOTA, start.plusSeconds(3600), ModelScope.ALL))

        then:
        def records = tracker.listConditions().collect {
            ((ConditionReading.Written) it.reading()).record()
        }
        records*.key() == [
            new ConditionKey('claude', 'team-a')
        ]
        records*.recordedBy() == [INSTANCE.value()]
        records*.recordedAt() == [start]

        and: 'the task is marked on the same tracker'
        new InMemoryTrackerHarness(tracker).thread(ref)*.held().findAll() == [
            new ConditionIdentity(new ConditionKey('claude', 'team-a'), ModelScope.ALL)
        ]
    }
}
