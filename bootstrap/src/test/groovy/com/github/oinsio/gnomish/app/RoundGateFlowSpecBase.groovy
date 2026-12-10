package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.pipeline.TrackerValidatorStub
import com.github.oinsio.gnomish.adapter.tracker.FixedTrackerAdapterFactory
import com.github.oinsio.gnomish.adapter.tracker.inmemory.CorrespondenceEntry
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTracker
import com.github.oinsio.gnomish.adapter.tracker.inmemory.InMemoryTrackerHarness
import com.github.oinsio.gnomish.app.port.secrets.fake.MapSecretsProvider
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.ConditionKey
import com.github.oinsio.gnomish.app.port.tracker.ConditionRecord
import com.github.oinsio.gnomish.app.port.tracker.ConditionRef
import com.github.oinsio.gnomish.app.port.tracker.ConditionText
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The take-level fixture of {@link RoundGateFlowSpec}, the identity spec of the round port (design D18
 * of add-subscription-limit-gate): a project whose one stage runs {@code claude} on the model {@code
 * claude-fake-main-1}, a real {@link TakeCommand} assembled through its production owners ({@link
 * TakeCommands}, so the binding is the one {@link SlotWiringFactory} chooses), the in-memory tracker
 * with one ready task, and the fake agent, whose every launch lands in an argv log.
 */
abstract class RoundGateFlowSpecBase extends Specification implements BareGitRepoFixture, AppAssemblyFixture, ApplicationArgumentsFixture {


    protected static final TaskRef REF = new TaskRef('GATE-1')
    protected static final ConditionKey KEY = new ConditionKey('claude', 'default')

    @TempDir
    Path tempDir

    Path projectDir
    Path launches
    RegisteredClone registeredClone
    /** The factory properties of every take of a feature: one fake agent link, made by the first take. */
    def factoryProperties
    /** The fake agent's scenario; a feature that changes it clears {@link #factoryProperties} and {@link #launches}. */
    String scenario = 'plain-round'
    /** The slot's clock at the start of each take. */
    Instant slotStart = TakeCommands.START
    InMemoryTracker tracker = new InMemoryTracker()
    InMemoryTrackerHarness harness = new InMemoryTrackerHarness(tracker)

    def setup() {
        projectDir = initWorkingRepo(tempDir, 'project')
        Files.createDirectories(projectDir.resolve('.gnomish/stages/build'))
        Files.writeString(projectDir.resolve('.gnomish/pipeline.yaml'), 'stages:\n  - build\n')
        Files.writeString(projectDir.resolve('.gnomish/stages/build/instructions.md'), 'build it\n')
        Files.writeString(projectDir.resolve('.gnomish/stages/build/stage.yaml'), '''\
purpose: build it
executor:
  type: agent-cli
  model: claude-fake-main-1
instructions: stages/build/instructions.md
advancement: auto
''')
        Files.writeString(projectDir.resolve('.gnomish/config.yaml'),
                'schemaVersion: "1"\nautonomy:\n  attemptLimit: 3\ntracker:\n  type: github\n'
                + '  github:\n    api-url: https://api.github.com\n    repo: acme/widgets\n')
        commitAll(projectDir)
        addOrigin(projectDir, tempDir)
        registeredClone = RegisteredCloneFixture.registered(tempDir.resolve('home'), projectDir)
        launches = Files.createDirectories(tempDir.resolve('agent')).resolve("${scenario}.log")
        harness.seed(REF, new TaskSnapshot(REF.id(), UntrustedText.tracker('title'), UntrustedText.tracker('body')),
                new TrackerTaskState.Ready(), AbortFacts.none())
    }

    /** The fake agent plays {@code next} from the next take on, its launches logged apart. */
    protected void playing(String next) {
        scenario = next
        factoryProperties = null
        launches = launches.resolveSibling("${next}.log")
    }

    /** A condition of the stage's executor and the factory's account, in force for an hour by default. */
    protected ConditionRef conditionOn(ModelScope scope, Instant resetsAt = TakeCommands.START.plusSeconds(3600)) {
        tracker.recordCondition(null, new ConditionRecord(KEY, 'quota', scope, resetsAt, 0,
                'factory-b', TakeCommands.START.minusSeconds(7200)), new ConditionText('provider hold', 'close to end it'))
    }

    /** A condition whose time came two minutes before the slot's clock: past its reset and the margin. */
    protected ConditionRef dueOn(ModelScope scope) {
        conditionOn(scope, TakeCommands.START.minusSeconds(120))
    }

    /** One take with {@code extra} arguments; returns its exit code. */
    protected int take(String... extra) {
        factoryProperties = factoryProperties ?: FakeAgentSupport.propertiesCapturingArgv(scenario, launches)
        def command = TakeCommands.of(
                newAssembly(factoryProperties, TakeCommands.slotTime(slotStart)), TaskGitFixture.real(), registeredClone, 'taskId',
                factoryProperties, new TrackerWiring([github: new FixedTrackerAdapterFactory({
                        tracker
                    })], MapSecretsProvider.NONE,
                TrackerValidatorStub.acceptingGithubSource(), VirtualTimeEquipment.create()),
                SandboxLifecyclePass.NONE, ContainerTakeSupportFixture.hostOnly())
        try {
            command.run(args((['take'] + extra.toList() + [
                "--dir=$projectDir".toString()
            ]) as String[]))
            throw new AssertionError('a take always ends by throwing its exit code')
        } catch (TakeExitCodeException exit) {
            exit.exitCode()
        }
    }

    protected List<List<String>> launched() {
        Files.exists(launches) ? FakeAgentSupport.capturedInvocations(launches) : []
    }

    protected List<CorrespondenceEntry> heldEntries() {
        harness.thread(REF).findAll {
            it.kind() == CorrespondenceEntry.Kind.HELD
        }
    }

    /** Seeds a second ready task, {@code ref}, beside {@link #REF}. */
    protected void seedReady(TaskRef ref) {
        harness.seed(ref, new TaskSnapshot(ref.id(), UntrustedText.tracker('title'), UntrustedText.tracker('body')),
                new TrackerTaskState.Ready(), AbortFacts.none())
    }

    /**
     * Returns {@link #REF} to {@code Ready}, as the reaper does after the claim TTL a held run's
     * release leaves it to: the task the condition held, ready again with its held fact.
     */
    protected void returnedByTheReaper() {
        harness.returnToReady(REF)
    }
}
