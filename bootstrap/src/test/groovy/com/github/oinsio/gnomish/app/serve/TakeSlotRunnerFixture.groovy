package com.github.oinsio.gnomish.app.serve

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger as LogbackLogger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.github.oinsio.gnomish.ServeProperties
import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.app.*
import com.github.oinsio.gnomish.app.ProviderHoldFixture
import com.github.oinsio.gnomish.app.lease.ClaimBeat
import com.github.oinsio.gnomish.app.lease.ClaimLossFlag
import com.github.oinsio.gnomish.app.port.git.BaseRefGit
import com.github.oinsio.gnomish.app.port.tracker.*
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.app.take.AbortFuse
import com.github.oinsio.gnomish.app.take.AbortHandler
import com.github.oinsio.gnomish.app.take.TaskSummaryAssembler
import com.github.oinsio.gnomish.baseref.BaseDefinition
import com.github.oinsio.gnomish.baseref.DefaultBranch
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.pipeline.*
import com.github.oinsio.gnomish.logtext.ShutdownPhase
import com.github.oinsio.gnomish.serveobservability.InstanceInfo
import com.github.oinsio.gnomish.serveobservability.ObservabilityPaths
import com.github.oinsio.gnomish.serveobservability.OutcomeCounts
import com.github.oinsio.gnomish.serveobservability.RunSummaryAccumulator
import com.github.oinsio.gnomish.serveobservability.json.LedgerJsonMapper
import com.github.oinsio.gnomish.serveobservability.writer.LedgerAppender
import com.github.oinsio.gnomish.serveobservability.writer.RotatingLedgerAppender
import com.github.oinsio.gnomish.serveobservability.writer.TaskOutcomeLedgerWriter
import com.github.oinsio.gnomish.status.AnchorLog
import com.github.oinsio.gnomish.status.PickupHolder
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.time.ZoneOffset
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import spock.lang.Specification
import spock.lang.TempDir
/**
 * The fixture of the {@link TakeSlotRunner} specs: a real project clone with a loadable one-stage
 * pipeline and a real origin, registered under the spec's home, and a slot runner assembled over it
 * through the production {@link SlotWiring} with the fake agent as the stage's executor. The
 * tracker and the daemon conditions are the spec's own, handed in.
 *
 * <p>Implements FR1, M2 of add-factory-serve.
 */
trait TakeSlotRunnerFixture implements BareGitRepoFixture, AppAssemblyFixture {

    static final InstanceId INSTANCE = new InstanceId('gnomish', 'ab12cd')
    static final int ABORT_THRESHOLD = 3
    static final String MDC_KEY = 'taskId'

    Path cloneDir
    RegisteredClone registeredClone
    GitProcessRunner gitRunner = new GitProcessRunner()

    /** Writes the slot's project clone with a real, loadable pipeline and a real origin; registers it. */
    void writeSlotClone(Path tempDir) {
        cloneDir = initWorkingRepo(tempDir, 'my-project')
        Files.createDirectories(cloneDir.resolve('.gnomish/stages/build'))
        Files.writeString(cloneDir.resolve('.gnomish/instructions.md'), 'build it\n')
        // FR13, D14 of add-base-ref-resolution: a fresh claim reads its task tier from git objects
        // at the resolved base commit, so this clone carries a real, loadable pipeline too,
        // alongside the root-level instructions.md #stage() names.
        Files.writeString(cloneDir.resolve('.gnomish/pipeline.yaml'), 'stages:\n  - build\n')
        Files.writeString(cloneDir.resolve('.gnomish/stages/build/instructions.md'), 'build it\n')
        Files.writeString(cloneDir.resolve('.gnomish/stages/build/stage.yaml'), '''\
purpose: purpose
executor:
  type: agent-cli
  model: model-x
instructions: stages/build/instructions.md
advancement: auto
''')
        Files.writeString(cloneDir.resolve('.gnomish/config.yaml'), '''\
schemaVersion: "1"
autonomy:
  attemptLimit: 3
tracker:
  type: github
  github:
    api-url: https://api.github.com
    repo: acme/widgets
''')
        gitRunner.run(cloneDir, 'add', '.gnomish')
        gitRunner.run(cloneDir, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit', '-m', 'init')
        // FR2, FR13 of add-base-ref-resolution: a fresh claim resolves and refreshes its base
        // against a real 'origin' remote before it ever reaches branch creation.
        addOrigin(cloneDir, tempDir)
        registeredClone = RegisteredCloneFixture.registered(tempDir.resolve('home'), cloneDir)
    }

    static TrackerTask workingTask(String taskId) {
        new TrackerTask(
                new TaskRef(taskId), new TaskSnapshot(taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body')),
                new TrackerTaskState.Working(INSTANCE.value()), AbortFacts.none(), false)
    }

    static StageDefinition stage() {
        new StageDefinition(
                'build', 'purpose', [], [],
                new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
                'instructions.md', [],
                new AutonomyLimits(3), AdvancementMode.AUTO)
    }

    static PipelineDefinition pipeline() {
        new PipelineDefinition('1', new AutonomyLimits(3), [stage()])
    }

    TakeSlotRunner slotRunnerOver(Path tempDir, Tracker tracker, DaemonConditions conditions) {
        // The fake agent binary (plain-round: one delivering round) instead of the default
        // `claude`: the stage's AGENT_CLI executor really spawns this binary, and CI has no real
        // claude on PATH.
        def properties = testProperties(
                agentCliBinary: FakeAgentSupport.propertiesFor('plain-round').agentCliBinary())
        // The slot's git is decorated through the same owner the serve assembly point uses (D6 of
        // introduce-slot-wiring), so a gate scenario sees the slot's real refresh.
        def assembly = newAssembly(properties, VirtualTimeEquipment.create())
        def abortHandler = new AbortHandler(tracker, assembly.timeEquipment().clock())
        def wiring = new SlotWiring(
                assembly, RemoteOutageGates.signaling(TaskGitFixture.real(), conditions),
                registeredClone, MDC_KEY, new AbortFuse(abortHandler, ABORT_THRESHOLD), [],
                ContainerTakeSupportFixture.hostOnly(), new ClaimTenure(ClaimBeat.NONE, new ClaimLossFlag()),
                new TrustedBaseContext(BaseDefinition.none(), new DefaultBranch(currentBranch(cloneDir))), ProviderHoldFixture.recorder(tracker, assembly.timeEquipment().clock()), new PickupHolder())
        new TakeSlotRunner(
                wiring, new RunOrder(cloneDir, null, pipeline(), false),
                tracker, INSTANCE, conditions)
    }
}
