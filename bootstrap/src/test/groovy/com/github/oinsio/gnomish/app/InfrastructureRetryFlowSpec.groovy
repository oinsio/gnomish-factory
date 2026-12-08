package com.github.oinsio.gnomish.app

import com.fasterxml.jackson.databind.node.JsonNodeFactory
import com.github.oinsio.gnomish.adapter.agent.program.ProgramRoundEquipment
import com.github.oinsio.gnomish.adapter.check.SandboxCheckEnvironmentSource
import com.github.oinsio.gnomish.adapter.engine.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.ContainerHarvestFetch
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.app.describe.ProgramBounds
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource
import com.github.oinsio.gnomish.app.port.check.FreshBoxSource
import com.github.oinsio.gnomish.app.port.git.LastRegisteredCommit
import com.github.oinsio.gnomish.app.sandboxlifecycle.LeftoverReclaim
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.Engine
import com.github.oinsio.gnomish.domain.engine.EnginePorts
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.AttemptCommitWorkspace
import com.github.oinsio.gnomish.domain.engine.port.DiskThresholds
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.engine.time.TimeEquipment
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorDeclaration
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.Threshold
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.executorcontract.Describe
import com.github.oinsio.gnomish.executorcontract.EnforcementLevel
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.sandbox.DenialRestoration
import com.github.oinsio.gnomish.sandbox.SandboxEgress
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.sandbox.environment.BoxEquipment
import com.github.oinsio.gnomish.sandbox.environment.BoxGitLink
import com.github.oinsio.gnomish.sandbox.environment.BoxHeadroom
import com.github.oinsio.gnomish.sandbox.environment.BoxTiming
import com.github.oinsio.gnomish.sandbox.environment.ContainerEnvironments
import com.github.oinsio.gnomish.sandbox.environment.DockerCli
import com.github.oinsio.gnomish.sandbox.environment.GuardImageAvailability
import com.github.oinsio.gnomish.sandbox.environment.ImageContractCheck
import com.github.oinsio.gnomish.sandbox.environment.SequentialBoxSuffixes
import com.github.oinsio.gnomish.sandbox.environment.StampFixture
import com.github.oinsio.gnomish.sandbox.environment.TestDockerCommand
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import com.github.oinsio.gnomish.testfixtures.TestLaws
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.InstantSource
import java.util.concurrent.TimeUnit
import spock.lang.IgnoreIf
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * The identity spec of the {@code InfrastructureRetry} row (FR12 of add-decision-arbiter, design
 * D14): on the real medium — the production {@link ContainerEnvironments} over the installation's
 * Docker, the production {@link SandboxCheckEnvironmentSource} giving a {@code program} verdict check a
 * fresh box per request — a check whose first box's guard is stopped before its request passes on the
 * program's verdict in a second box. The two values the design claims are one: the box the retry runs
 * in is a new box, bound and released by the one owner, never the box whose guard died. The engine
 * runs one stage whose own round completes, its check routed through the production registry entry of
 * the law's program ({@code HandAssembledCheckDispatch.routedBoxed}); the program is the image's
 * {@link FakeAgentSandboxImage#PASSING_PROGRAM}, which answers a passing verdict.
 *
 * <p>Docker- and guard-image-gated: skips cleanly with no daemon or no pullable mitmproxy image.
 */
@Timeout(value = 600, unit = TimeUnit.SECONDS)
@IgnoreIf(
value = {
    !GuardImageAvailability.available()
},
reason = 'Docker daemon or guard image unavailable — Docker is a dev/CI prerequisite for the container E2E layer')
class InfrastructureRetryFlowSpec extends Specification implements BareGitRepoFixture {

    static final String NAME = 'judge-bot'

    @TempDir
    Path tempDir

    Path cloneDir
    String key
    String commit

    /** The guard containers stopped before their box's request, in order. */
    final List<String> stopped = []

    /** The boxes acquired, and those released, in order. */
    int acquired
    int released

    def setup() {
        key = "retry-${System.nanoTime()}"
        cloneDir = initWorkingRepo(tempDir, 'retry-project')
        Files.writeString(cloneDir.resolve('seed.txt'), 'seed\n')
        commitAll(cloneDir)
        commit = gitOutput(cloneDir, 'rev-parse', 'HEAD')
        gitOutput(cloneDir, 'branch', "gnomish/${key}")
    }

    def cleanup() {
        ContainerE2eDocker.removeTaskObjects(key)
    }

    // Scenario: executor/infrastructure-retry / A check whose guard died passes in a second box
    def "FR12, D14: a program check whose first box's guard is stopped passes on its verdict in a second, new box"() {
        when:
        def outcome = run()

        then: 'the check passed — its stage the only one — so the task completed, no attempt burned'
        outcome instanceof TaskOutcome.Completed
        outcome.finalState().attemptsUsed() == 0

        and: 'two boxes were bound and both released; only the first one\'s guard was stopped, and the second is another box'
        acquired == 2
        released == 2
        stopped.size() == 1
    }

    private TaskOutcome run() {
        def check = new VerifyCheck.Executor(VerifyCheck.Token.EXECUTOR, NAME, 'judge', [:], Duration.ofSeconds(30),
        Duration.ofMinutes(5), VerifyCheck.TimeoutClass.QUALITY, [], Threshold.ERROR, [], Severity.DEFAULT)
        def stage = new StageDefinition('build', 'purpose', [], [],
        new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]), 'instructions.md', [check],
        new AutonomyLimits(1), AdvancementMode.AUTO)
        def definition = new PipelineDefinition('1', new AutonomyLimits(1), [stage], null, [
            new ExecutorDeclaration(NAME, ExecutorDeclaration.Type.PROGRAM, [
                'sh',
                FakeAgentSandboxImage.PASSING_PROGRAM
            ], [:], [], [])
        ])
        def clock = new VirtualClock()
        def time = VirtualTimeEquipment.on(clock)
        // real-time-wiring: the program runs in a real Docker box, which stamps its exec on the wall
        //     clock, and the program round measures its wall time against that stamp.
        def real = new TimeEquipment(InstantSource.system(), new ThreadSleeper())
        def equipment = new ProgramRoundEquipment(ProgramBounds.DEFAULTS, real,
                TestChildEnvironment.hostAllowlist().programGrant(),
                Files.createDirectories(tempDir.resolve('stderr')), LastRegisteredCommit.NONE)
        def port = HandAssembledCheckDispatch.routedBoxed(completedStage(), DescribedLaws.described([(NAME): describe()]),
        definition, cloneDir, BuiltInEntriesFixture.of(clock), equipment, guardStoppedOnce())
        def ports = new EnginePorts(port, new RecordingEventListener(), new InMemoryAttemptPersistence(), time,
                RoundIdentity.inPlace())
        def context = new TaskContext(key, UntrustedText.tracker('t'), UntrustedText.tracker('b'), [])
        new Engine().run(definition, context, TaskState.atStageStart('build'), {
            -> commit
        } as AttemptCommitWorkspace, ports)
    }

    /** The production fresh boxes, the first box's guard stopped once it is acquired. */
    private FreshBoxSource guardStoppedOnce() {
        def boxes = new SandboxCheckEnvironmentSource(environments(), "gnomish/${key}", TestLaws.empty())
        return { String attemptCommit, List<String> egress ->
            def box = boxes.freshBox(attemptCommit, egress)
            if (++acquired == 1) {
                def guard = TestDockerCommand.succeed([
                    'ps',
                    '--format',
                    '{{.Names}}'
                ]).readLines().find {
                    it.startsWith('gnomish-guard-') && it.contains(key)
                }
                assert guard != null
                TestDockerCommand.succeed(['stop', guard])
                stopped << guard
            }
            new CheckEnvironmentSource.Acquired() {
                        TaskExecutionEnvironment environment() {
                            box.environment()
                        }

                        void close() {
                            released++
                            box.close()
                        }
                    }
        } as FreshBoxSource
    }

    /** The per-task seam over the installation's real Docker, as {@code ContainerModeIsolationE2ESpec} builds it. */
    private ContainerEnvironments environments() {
        // real-time-wiring: a real Docker box, whose guard readiness the self-check's pause must
        //     really wait for (end-to-end layer); the retry owner's own waits stay on virtual time.
        def timing = new BoxTiming(new TimeEquipment(InstantSource.system(), new ThreadSleeper()), Duration.ofMinutes(5))
        new ContainerEnvironments(
                new BoxEquipment(new DockerCli(timing.dockerCommandTimeout()),
                new SandboxProperties(FakeAgentSandboxImage.ensureBuiltWithVerdictProgram(), null, null, null, [], false, null, null,
                null, null, null, null),
                SandboxEgress.none(), timing, tempDir.resolve('guard-config'),
                ImageContractCheck.current(), new SequentialBoxSuffixes(),
                new BoxHeadroom(DiskThresholds.DEFAULTS, LeftoverReclaim.NONE)),
                key,
                new BoxGitLink(cloneDir, new ContainerHarvestFetch(new GitProcessRunner(), cloneDir)),
                ChildEnvAllowlist.none(),
                StampFixture.manual('test-project'),
                { -> DenialRestoration.none() },
                [])
    }

    /** A stage chain whose every round completes: the subject is the check. */
    private static StageExecutor completedStage() {
        { StageExecutor.Request request ->
            ExecutionResult.completed(ExecutorUsage.none(), new ToolTrace(
                    new AttemptKey(request.context().taskId(), request.stage().name(), request.attempt()), []), [])
        } as StageExecutor
    }

    private static Describe describe() {
        new Describe(1, UntrustedText.subprocess('1'), [Role.VERDICT], [],
        JsonNodeFactory.instance.objectNode(), [], [], null, [], EnforcementLevel.PROMPT_ONLY, true, false)
    }
}
