package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.app.condition.ConditionWiring
import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.git.TaskWorktreeGit
import com.github.oinsio.gnomish.app.port.pipeline.PipelineSource
import com.github.oinsio.gnomish.app.port.run.ProviderHoldLine
import com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.ConditionText
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.GatedRound
import com.github.oinsio.gnomish.domain.engine.port.Sleeper
import com.github.oinsio.gnomish.domain.pipeline.TrackerConfig
import com.github.oinsio.gnomish.status.PickupHolder
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import spock.lang.Specification

/**
 * The round gate's bindings (FR8, FR13 of add-subscription-limit-gate, design D7, D8, D18): the slot
 * wiring of {@code serve} and of bare {@code take} attaches the condition wiring that refuses a round a
 * condition in force covers; the slot wiring of an explicit {@code take <ref>} attaches the one that
 * admits every round. Both are over the bound tracker, the factory's accounts and the slot's clock,
 * and build each run's gate over the law the run is bound to.
 */
class SlotWiringRoundGateSpec extends Specification implements RunChainFakes {

    private static final TrackerConfig CONFIG = new TrackerConfig('github', 5)
    private static final Instant NOW = Instant.parse('2026-12-09T12:00:00Z')

    final InMemoryTracker tracker = new InMemoryTracker()
    final List<ConditionWiring> attached = []

    private SlotWiringFactory factory() {
        def time = VirtualTimeEquipment.on(new VirtualClock(NOW), { Duration d -> } as Sleeper)
        def sourced = Mock(RunAssembly) {
            timeEquipment() >> time
            withConditionWiring(_) >> { ConditionWiring wiring ->
                attached << wiring
                Stub(RunAssembly) {
                    timeEquipment() >> time
                }
            }
        }
        def plain = Stub(RunAssembly) {
            withExtraListener(_) >> Stub(RunAssembly) {
                withPipelineSource(_) >> sourced
            }
        }
        new SlotWiringFactory(plain, RegisteredCloneFixture.provider(CLONE), 'taskId', ContainerTakeSupportFixture.hostOnly(),
                Stub(PipelineSource), new ProviderHoldLine(ZoneOffset.UTC), new PickupHolder())
    }

    private BoundTracker bound() {
        new BoundTracker(pipeline(), DEFAULT_TRUSTED_BASE, CONFIG, Stub(TrackerAdapterFactory), tracker, INSTANCE,
                ProviderHoldFixture.ACCOUNTS)
    }

    private TaskGit git() {
        new TaskGit(Stub(TaskStoreGit), Stub(TaskBranchGit), Stub(TaskWorktreeGit), new ClaimEpochBook())
    }

    private TakeHeartbeat heartbeat() {
        TakeHeartbeat.forRun(tracker, CONFIG, VirtualTimeEquipment.on(FIXED_CLOCK, { Duration d -> } as Sleeper))
    }

    /** Whether the gate {@code wiring} builds over the run's law refuses the stage round a condition covers. */
    private boolean refusesCovered(ConditionWiring wiring) {
        tracker.recordCondition(null, new ConditionRecord(new ConditionKey('claude', 'default'), 'quota', ModelScope.ALL,
                NOW.plusSeconds(600), 0, 'factory-b', NOW), new ConditionText('provider hold', 'held'))
        try {
            wiring.gateFor(pipeline()).admit(new GatedRound.Stage('claude', pipeline().stages()[0].executor()))
            false
        } catch (ProviderHoldRefusal ignored) {
            true
        }
    }

    def "FR8: bare take's slot wiring binds the gate that refuses a covered round"() {
        when:
        factory().slotWiring(bound(), git(), heartbeat())

        then:
        attached.size() == 1
        refusesCovered(attached[0])
    }

    def "FR8: serve's slot wiring binds the gate that refuses a covered round"() {
        when:
        factory().slotWiring(bound(), git(), heartbeat(), Stub(com.github.oinsio.gnomish.domain.engine.port.EngineEventListener))

        then:
        attached.size() == 1
        refusesCovered(attached[0])
    }

    // Scenario: tracker/tracker-take / Explicit take runs under an open condition
    def "FR13: an explicit take's slot wiring binds the gate that admits every round"() {
        when:
        def wiring = factory().explicitSlotWiring(bound(), git(), heartbeat())

        then:
        wiring != null
        attached.size() == 1
        !refusesCovered(attached[0])
    }
}
