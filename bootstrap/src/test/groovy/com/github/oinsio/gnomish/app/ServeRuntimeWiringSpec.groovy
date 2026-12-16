package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTrackerHarness
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.ConditionText
import com.github.oinsio.gnomish.app.port.tracker.HeartbeatResult
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.domain.engine.EngineEvent
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.UsageCost
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.serveobservability.ObservabilityPaths
import com.github.oinsio.gnomish.status.PickupBaseline
import com.github.oinsio.gnomish.status.PickupHolder
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * What {@link ServeRuntimeAssembly} wires into the daemon, proven by the effect each wiring has on
 * a real {@code gnomish serve --drain} pass — a real git project, a real {@link InMemoryTracker}
 * and the fake agent binary — never by reading the private fields of the objects it built.
 *
 * <p>Each feature names the effect that exists only if the wiring does: the progress line a beat
 * writes into the claim (the heartbeat is real and its listener sees the engine's events), the
 * {@code taskOutcome} line in the ledger (the ledger writer is attached to the slot runner), and
 * the {@code tracker} section of the snapshot (the feed polls through the health decorator the
 * snapshot reads), and the {@code roundOutcome} line (the slots' engines fan into the round writer),
 * and an unclaimed ready task under a provider condition covering every model (the feed's hold
 * question lists the served tracker's conditions), and the daemon's pickup holder (every slot's
 * engine fans into it, and a slot's claim starts the task's pickup in it).
 *
 * <p>Implements FR13 of add-factory-serve. Implements FR8, FR11 of add-serve-observability. Implements
 * NFR-O2, UX3 of define-executor-contract. Implements FR7 of add-subscription-limit-gate. Implements
 * FR5, FR8 of fix-untruthful-operator-reports.
 */
@Timeout(120)
class ServeRuntimeWiringSpec extends Specification
implements BareGitRepoFixture, AppAssemblyFixture, ApplicationArgumentsFixture, ServeObservabilityFixture {

    private static final TaskRef REF = new TaskRef('PROJ-1')
    private static final String INSTANCE_NAME = 'factory-01' // FakeAgentSupport.propertiesFor's instance name
    /** The task's totals a reader hands the holder; a baseline equal to it means "no entry". */
    private static final UsageSnapshot AT_RESULT = new UsageSnapshot([:], UsageCost.NONE, 99, null)
    /** The totals an earlier pickup of the task in this process started from. */
    private static final UsageSnapshot STALE = new UsageSnapshot([:], UsageCost.NONE, 7, null)

    /** The daemon's pickup holder, handed to the drain so the spec can read what the slots fed it. */
    PickupHolder pickups = new PickupHolder()

    @TempDir
    Path tempDir

    Path projectDir
    Path homeDir

    /** The registered project's serve directory for the configured instance (FR10 of add-project-registry). */
    private Path serveDir() {
        homeDir.resolve("projects/${RegisteredCloneFixture.PROJECT}/serve/${INSTANCE_NAME}")
    }
    /** Every progress payload a beat wrote, in order; appended to from the heartbeat thread. */
    List<String> beatPayloads = Collections.synchronizedList(new ArrayList<String>())
    InMemoryTracker tracker = new InMemoryTracker() {
        @Override
        HeartbeatResult heartbeat(TaskRef ref, String progressPayload) {
            beatPayloads << progressPayload
            super.heartbeat(ref, progressPayload)
        }
    }

    def setup() {
        projectDir = initWorkingRepo(tempDir, 'project')
        // A beat interval far below the slow round's two seconds, so beats land mid-round.
        writeMinimalProject(projectDir, '100ms')
        commitAll(projectDir)
        // FR5, FR13 of add-base-ref-resolution: a real serve startup resolves and refreshes its
        // base against a real 'origin' remote, never the clone's local HEAD.
        addOrigin(projectDir, tempDir)
        homeDir = tempDir.resolve('home')
    }

    private void seedReadyTask() {
        new InMemoryTrackerHarness(tracker).seed(
                REF, new TaskSnapshot(REF.id(), UntrustedText.tracker('Add widgets'), UntrustedText.tracker('please add widgets')),
                new TrackerTaskState.Ready(), AbortFacts.none())
    }

    private void drain(String scenario) {
        def properties = FakeAgentSupport.propertiesFor(scenario)
        newDrainCommand(properties, newAssembly(properties),
                RegisteredCloneFixture.unregistered(homeDir, projectDir), fakeFactory(tracker), pickups)
                .run(args('serve', "--dir=$projectDir", '--drain'))
    }

    def "FR13: the held claim is beaten by the real heartbeat, with the stage the engine reported"() {
        given: 'one Ready task and a round that stays in flight for a couple of seconds'
        seedReadyTask()

        when:
        drain('plain-round-slow')

        then: 'the round really ran to delivery'
        tracker.fetchTask(REF).state() instanceof TrackerTaskState.Finished

        and: 'a beat reached the tracker — the no-op ClaimBeat.NONE would write none'
        !beatPayloads.isEmpty()

        and: "a beat carried the engine's own stage — only a progress listener joined into the " +
        'assembly the slot ran with can see it; without it every beat says (pending)'
        beatPayloads.any { it.startsWith('stage=build ') }
    }

    def "FR11: a delivered task leaves its taskOutcome line in the ledger"() {
        given:
        seedReadyTask()

        when:
        drain('plain-round')

        then: 'the round really ran to delivery'
        tracker.fetchTask(REF).state() instanceof TrackerTaskState.Finished

        and: 'the slot runner wrote its outcome through the attached ledger writer'
        def ledgerFile = ObservabilityPaths.ledgerFile(serveDir(), LocalDate.now(ZoneOffset.UTC))
        readLedgerLines(ledgerFile)*.get('type')*.asText().count('taskOutcome') == 1
    }

    // NFR-O2, UX3 of define-executor-contract: the slots' engines fan into the roundOutcome writer
    //     through the forwarding stand-in the root binds once the ledger appender exists.
    def "NFR-O2: a delivered task's round leaves its roundOutcome line in the ledger"() {
        given:
        seedReadyTask()

        when:
        drain('plain-round')

        then: 'one line for the one agent-cli round, beside the taskOutcome line'
        def ledgerFile = ObservabilityPaths.ledgerFile(serveDir(), LocalDate.now(ZoneOffset.UTC))
        def rounds = readLedgerLines(ledgerFile).findAll {
            it.get('type').asText() == 'roundOutcome'
        }
        rounds.size() == 1
        rounds[0].get('taskId').asText() == REF.id()
        rounds[0].get('executor').asText() == 'claude@built-in'
        rounds[0].get('role').asText() == 'transform'
        rounds[0].get('status').asText() == 'completed'
    }

    // Nothing but the feed touches the tracker on an empty drain: no claim means no beat, and the
    // standing reaper's first tick is a whole default interval away.
    def "FR8: the feed polls through the health decorator the snapshot reads"() {
        when: 'a drain over an empty queue'
        drain('plain-round')

        then: "the snapshot's tracker section records the feed's successful poll"
        def tracker = readJson(ObservabilityPaths.snapshotFile(serveDir())).get('tracker')
        !tracker.get('lastSuccessAt').isNull()
        tracker.get('consecutiveFailures').asInt() == 0
    }

    // FR7 of add-subscription-limit-gate: the feed's hold question reads the provider conditions of
    //     the served tracker, judged by the startup law and the factory's accounts (no setting: the
    //     stage's claude runs under 'default'). With the feed built over none, the task is delivered.
    def "FR7: the feed of a real serve claims nothing under a provider condition covering every model"() {
        given: 'one Ready task, and a condition with no reset instant on the account the factory runs claude under'
        seedReadyTask()
        tracker.recordCondition(null, new ConditionRecord(new ConditionKey('claude', 'default'), 'quota', ModelScope.ALL,
                null, 0, 'another-instance', Instant.parse('2026-12-09T12:00:00Z')), new ConditionText('provider hold', 'held'))

        when:
        drain('plain-round')

        then: 'the drain stopped on the held feed: the task was never claimed'
        tracker.fetchTask(REF).state() instanceof TrackerTaskState.Ready
    }

    // FR5, D3 of fix-untruthful-operator-reports: the slot's listener composite carries the daemon's
    //     pickup holder, so the run start of a fresh task reaches it. Without the holder in the
    //     composite the holder has no entry and reads the task's totals back.
    def "FR5: a slot's engine run fans its run start into the daemon's pickup holder"() {
        given:
        seedReadyTask()

        when:
        drain('plain-round')

        then: 'the round really ran to delivery'
        tracker.fetchTask(REF).state() instanceof TrackerTaskState.Finished

        and: "the holder kept the fresh task's start: nothing spent before this pickup"
        pickups.baseline(REF.id(), AT_RESULT).totals().rounds() == 0
    }

    // FR5, D3 of fix-untruthful-operator-reports (Risks, first bullet): the slot's claim starts the
    //     task's pickup before its engine runs, so what an earlier pickup of the same task left in
    //     this process is not this pickup's baseline. Without the start the first baseline stands.
    def "FR5: a slot's claim starts the pickup, dropping what an earlier pickup of the task left"() {
        given: 'one Ready task, and an earlier pickup of it in this process that started from seven rounds'
        seedReadyTask()
        pickups.onEvent(new EngineEvent.RunStarted(REF.id(), new Position.AtStage('build'), 7, STALE))

        when:
        drain('plain-round')

        then:
        tracker.fetchTask(REF).state() instanceof TrackerTaskState.Finished

        and: "the baseline is this pickup's own start, not the earlier one's"
        pickups.baseline(REF.id(), AT_RESULT).totals().rounds() == 0
    }
}
