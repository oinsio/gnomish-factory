package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.ServeProperties
import com.github.oinsio.gnomish.adapter.pipeline.TrackerValidatorStub
import com.github.oinsio.gnomish.app.git.TaskWorktreePath
import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.git.BranchAdoption
import com.github.oinsio.gnomish.app.port.git.BranchLocation
import com.github.oinsio.gnomish.app.port.git.HostGitRounds
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.git.TaskWorktreeGit
import com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal
import com.github.oinsio.gnomish.app.port.secrets.fake.MapSecretsProvider
import com.github.oinsio.gnomish.app.port.tracker.ClaimResult
import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.Sleeper
import com.github.oinsio.gnomish.domain.pipeline.TrackerConfig
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * FR14, D4 of add-subscription-limit-gate: a single-shot {@code take} whose claimed run meets a
 * provider hold — the executor answered {@code quota} or {@code credit} mid-round — ends on the
 * typed result: the claim released plain, no abort marker and no park, the command's one coded line
 * naming the executor, the reason and when the hold ends, and exit 17.
 *
 * <p>The run is real from the dispatcher down — real disposition, real fresh claim, a real engine
 * over the domain's scripted port fakes, whose executor raises the refusal the one contract mapping
 * raises — with git and tracker scripted at the edges, the shape {@code TakeSummaryAnchorSpec} uses.
 * So the refusal is shown to cross the engine and the take chain to the dispatch's classification.
 */
@Timeout(10)
class TakeProviderHeldSpec extends Specification implements RunChainFakes {

    private static final Logger LOG = LoggerFactory.getLogger(TakeProviderHeldSpec)
    private static final TrackerConfig TRACKER_CONFIG = new TrackerConfig('github', 3)
    private static final ServeProperties SERVE_PROPERTIES = new ServeProperties(
    1, Duration.ofMillis(1), null, null, null, null, null, null, null, null)
    private static final Instant RESET = Instant.parse('2027-01-15T08:00:00Z')

    /** The operator's zone the take's renderer is handed: never the machine's, and not UTC, so both readings show. */
    private static final ZoneId MOSCOW = ZoneId.of('Europe/Moscow')

    @TempDir
    Path tempDir

    Path cloneDir
    RegisteredClone registeredClone
    LogCaptureSupport capture
    Tracker tracker = Mock(Tracker) {
        listConditions() >> []
    }

    def setup() {
        cloneDir = tempDir.resolve('gnomish-clone')
        registeredClone = RegisteredCloneFixture.unregistered(tempDir.resolve('home'), cloneDir)
        Files.createDirectories(cloneDir)
        Files.createDirectories(TaskWorktreePath.resolve(registeredClone, 'PROJ-1'))
        capture = LogCaptureSupport.attach(TakeProviderHeldSpec)
    }

    def cleanup() {
        capture.detach()
    }

    private TakeDispatcher dispatcher(RunAssembly assembly, TakeHeartbeat heartbeat) {
        def store = Stub(TaskStoreGit) {
            taskRepository(_) >> Stub(TaskLifecycleStore)
            attemptPersistence(_, _, _) >> new InMemoryAttemptPersistence()
            readRecordedTask(_, _) >> Optional.of(LoadedBranchFixtures.documents(freshRecord(), StartStates.at('build')))
        }
        def branches = Stub(TaskBranchGit) {
            locate(_, _) >> new BranchLocation.NotFound()
            adopt(_, _, _) >> { Path clone, String taskId, BranchLocation location ->
                new BranchAdoption.AlreadyLocal(taskId)
            }
            classifyShape(_, _) >> new BranchShape.Bare()
        }
        def git = new TaskGit(
                store, branches, Stub(TaskWorktreeGit), HostGitRounds.NONE, refreshingBaseRefGit(), new ClaimEpochBook())
        new TakeDispatcher(
                slotWiring(assembly, git, tracker, registeredClone, ContainerTakeSupportFixture.hostOnly(), heartbeat.tenure(),
                DEFAULT_TRUSTED_BASE, MOSCOW),
                testProperties(),
                new TrackerWiring(['github': Stub(TrackerAdapterFactory)], MapSecretsProvider.NONE, TrackerValidatorStub.acceptingGithubSource(), VirtualTimeEquipment.create()),
                TakeoverConfirmation.UNAVAILABLE)
    }

    /** One {@code take <ref>} whose only round meets {@code hold}; returns the exit code. */
    private int takeMeeting(ProviderHoldRefusal hold) {
        def executor = new ScriptedExecutor()
        executor.toThrow = hold
        def heartbeat = TakeHeartbeat.forRun(tracker, TRACKER_CONFIG, VirtualTimeEquipment.on(new VirtualClock(), { Duration d -> } as Sleeper))
        try {
            TakeRefDispatch.run(dispatcher(assemblyRunning(executor), heartbeat),
                    new TakeArguments(cloneDir, ['github:o/r#1'], null, false, false),
                    new BoundTracker(completingPipeline(), DEFAULT_TRUSTED_BASE, TRACKER_CONFIG, Stub(TrackerAdapterFactory), tracker,
                    INSTANCE, ProviderHoldFixture.ACCOUNTS), SERVE_PROPERTIES, LOG)
        } catch (TakeExitCodeException exit) {
            return exit.exitCode()
        }
        throw new AssertionError('take returned without an exit code')
    }

    private List<String> heldLines() {
        capture.list.findAll {
            it.formattedMessage.startsWith(OperatorEvent.TAKE_PROVIDER_HELD.head())
        }.collect {
            assert it.level == Level.WARN
            it.formattedMessage
        }
    }

    // FR14, D4, UX4: a quota hold met by the claimed run's round exits 17 with the claim released
    // plain — no abort marker, no park report — and one coded line naming the account, the executor
    // and the reset time in the operator's zone and in UTC.
    // Scenario: tracker/tracker-take / A quota hold exits 17
    def "FR14, UX4: a quota hold in a single-shot take exits 17 naming the account, the executor and the reset time"() {
        given:
        tracker.fetchTask(REF) >>> [
            readyTask(),
            heldByUs(),
            heldByUs()
        ]
        tracker.claim(REF, INSTANCE.value()) >> new ClaimResult.Acquired(new ClaimEpoch(1))

        when:
        def code = takeMeeting(new ProviderHoldRefusal('claude', InfrastructureReason.QUOTA, RESET, new ModelScope(['opus'])))

        then: 'FR5 (design D10): the condition recorded under the default account, the task marked, the claim released'
        1 * tracker.recordCondition(null, { ConditionRecord record ->
            record.key() == new ConditionKey('claude', 'default') && record.resetsAt() == RESET
        }, _) >> new ConditionRef('condition-1')
        1 * tracker.markHeld(REF, new ConditionIdentity(new ConditionKey('claude', 'default'), new ModelScope(['opus'])), _)
        1 * tracker.release(REF)
        0 * tracker.recordAbort(_, _)
        0 * tracker.park(_, _, _)
        code == 17

        and:
        def lines = heldLines()
        lines.size() == 1
        lines[0] == OperatorEvent.TAKE_PROVIDER_HELD.head() + 'provider hold: Task github:o/r#1 claim released' +
                ' (the reaper returns it to Ready after the claim TTL):' +
                " account 'default': executor 'claude' reported a provider hold (quota) until" +
                ' 2027-01-15 11:00:00 Europe/Moscow (2027-01-15 08:00:00 UTC) on the models [opus];' +
                ' the round is not recorded and no stage attempt is burned'
    }

    // FR14, FR10, D4: a credit hold names no reset time, so the line says how it ends.
    // Scenario: tracker/tracker-take / A hold without a time says so
    def "FR14: a credit hold names its reason and says a human closes its condition task"() {
        given:
        tracker.fetchTask(REF) >>> [
            readyTask(),
            heldByUs(),
            heldByUs()
        ]
        tracker.claim(REF, INSTANCE.value()) >> new ClaimResult.Acquired(new ClaimEpoch(1))

        when:
        def code = takeMeeting(new ProviderHoldRefusal('claude', InfrastructureReason.CREDIT, null, ModelScope.ALL))

        then:
        1 * tracker.recordCondition(null, _, _) >> new ConditionRef('condition-1')
        code == 17
        1 * tracker.release(REF)
        0 * tracker.recordAbort(_, _)
        0 * tracker.park(_, _, _)

        and:
        def lines = heldLines()
        lines.size() == 1
        lines[0].contains("account 'default': executor 'claude' reported a provider hold (credit) with no reset time")
        lines[0].endsWith('; the hold ends when a human closes its condition task'
                + " (every open condition task of executor 'claude', account 'default' on every model)")
    }
}
