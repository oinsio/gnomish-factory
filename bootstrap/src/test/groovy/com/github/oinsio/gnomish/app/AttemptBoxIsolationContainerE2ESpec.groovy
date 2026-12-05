package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.e2e.gitea.GiteaContainerFixture
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.environment.GuardImageAvailability
import com.github.oinsio.gnomish.sandbox.environment.StampFixture
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import spock.lang.AutoCleanup
import spock.lang.IgnoreIf
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * Task 11.1 of harden-verification-integrity (G5, G6, M4, M5, NFR-P1; design D11, D13, D14, D15;
 * ADR 0021), against a real daemon through the production container run of a claimed task: the
 * fake agent's first attempt leaves a detached process and a file under the task user's home and
 * writes no work, so the attempt's command check fails; the second attempt runs in a new box that
 * holds neither and passes; the stage's manual checkpoint parks the task, which keeps its last round
 * box stopped. {@link AttemptBoxWitness} watches each step from inside the run; at each one the
 * production sweep, aged to a millisecond, judges the task's objects as this instance and as a
 * sibling and stops or removes none. Over the parked task it stops only the guard the keep left
 * running (ADR 0021, row 6). {@code NFR-P1 | box overhead per attempt} reports the second attempt's
 * two creations and their disposals, no dependency install in them: the opening of round 2 (round
 * 1's box disposed, round 2's created) and its verification box's creation and disposal.
 * Docker- and guard-image-gated: skips cleanly with no daemon or no pullable mitmproxy image.
 */
@Timeout(value = 600, unit = TimeUnit.SECONDS)
@IgnoreIf(
value = {
    !GuardImageAvailability.available()
},
reason = 'Docker daemon or guard image unavailable — Docker is a dev/CI prerequisite for the container E2E layer')
class AttemptBoxIsolationContainerE2ESpec extends Specification implements BareGitRepoFixture, AppAssemblyFixture {

    private static final String CLEAN = 'file=absent process=absent'
    private static final Set<String> OWNED = [
        'live tenure of this instance',
        'claim of the stamped epoch listed',
        'under minimum object age'
    ] as Set

    @Shared
    @AutoCleanup('stop')
    GiteaContainerFixture gitea = new GiteaContainerFixture()

    @TempDir
    Path tempDir

    Path cloneDir
    String taskId

    def setupSpec() {
        gitea.start()
    }

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'isolation-project')
        Files.createDirectories(cloneDir.resolve('.gnomish'))
        Files.writeString(cloneDir.resolve('.gnomish/instructions.md'), 'build it\n')
        commitAll(cloneDir)
        addRemote(cloneDir, 'origin', gitea.createRepository("isolation-${System.nanoTime()}"))
        gitExitCode(cloneDir, 'push', 'origin', 'HEAD:refs/heads/main')
    }

    def cleanup() {
        if (taskId != null) {
            ContainerE2eDocker.removeTaskObjects(taskId)
        }
    }

    /** One stage, two attempts, a command check on the work, a manual checkpoint after it. */
    private static PipelineDefinition pipeline() {
        new PipelineDefinition('1', new AutonomyLimits(2), [
            new StageDefinition('work', 'purpose', [], [],
            new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
            'instructions.md', [
                VerifyChecks.command('test -f output.txt')
            ], new AutonomyLimits(2), AdvancementMode.MANUAL)
        ])
    }

    // Scenario: sandbox/execution-environment / A retry starts in a new box
    // Scenario: sandbox/execution-environment / A process left by a round does not reach the next attempt
    // Scenario: sandbox/execution-environment / Fresh box resets out-of-branch poisoning
    // Scenario: sandbox/execution-environment / A process left by the round cannot change a check's result
    // Scenario: sandbox/execution-environment / The round box waits for the verdict stopped
    // Scenario: sandbox/execution-environment / A passed or retried attempt disposes its round box
    // Scenario: sandbox/execution-environment / The verification box ends with the chain
    // Scenario: sandbox/sandbox-lifecycle / A round box waiting for its verdict is untouched
    // Scenario: sandbox/sandbox-lifecycle / This instance's kept box of a waiting task is not unowned
    // Scenario: sandbox/sandbox-lifecycle / A task awaiting a human is not judged
    def "G5, G6, M4, M5, NFR-P1: a retry runs in a new box free of the first attempt's leftovers, the park keeps the last box, and no sweep touches the running task"() {
        given: 'a claimed task whose gnome leaves a process and a home file on its first attempt'
        taskId = "CTN-ISO-${System.nanoTime() % 100000}"
        def image = FakeAgentSandboxImage.ensureBuilt('leftover-then-plain')
        def sandbox = new SandboxProperties(image, null, null, null, [], false, null, null, null, null, null, null)
        def factoryProps = testProperties(agentCliBinary: FakeAgentSandboxImage.BINARY)
        def scope = ContainerSupportFixture.standaloneScope()
        def witness = new AttemptBoxWitness(taskId, new SweepWitness(cloneDir, taskId, scope.instanceId(), image))
        def support = witness.over(ContainerSupportFixture.tracked(StampFixture.HELD, sandbox, factoryProps, scope))

        when: 'the run works the stage to its checkpoint'
        new ContainerGitModeRunner(newAssembly(factoryProps), TaskGitFixture.real(), support, LiveConsoleIO.onStdout())
                .run(new RunOrder(cloneDir, null, pipeline(), false),
                new TaskContext(taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body'), List.<Decision> of()),
                TaskState.atStageStart('work'))

        then: 'the second attempt passed and the task parked at the checkpoint'
        def stop = thrown(RunParkedException)
        stop.outcome() instanceof TaskOutcome.Paused

        and: 'the first round left both leftovers in its box; its check box and the next round box held neither'
        witness.probes['round 1 after its agent'] == 'file=present process=present'
        witness.probes['verification box 1'] == CLEAN
        witness.probes['round 2 at its open'] == CLEAN
        witness.probes['verification box 2'] == CLEAN

        and: 'each attempt had its own round box, the first one disposed when the second opened'
        witness.roundBoxes.size() == 2
        witness.roundBoxes.toSet().size() == 2
        !witness.facts['round 2: previous box exists at the open']

        and: 'each chain ran in its own verification box, beside a stopped round box, gone at the chain end'
        [1, 2].every { n ->
            !witness.facts["chain ${n}: round box running".toString()] && witness.facts["chain ${n}: verification boxes".toString()].size() == 1 &&
            witness.facts["chain ${n}: boxes left after its end".toString()].isEmpty()
        }
        witness.facts['chain 1: verification boxes'] != witness.facts['chain 2: verification boxes']

        when: 'the sweep runs over the parked task, twice'
        def kept = witness.roundBoxes.last()
        def suffix = kept.substring("gnomish-box-${taskId}-".length())
        def guard = "gnomish-guard-${taskId}-${suffix}".toString()
        witness.sweeps.pass('parked', true)
        witness.sweeps.pass('parked again', true)

        then: 'the last round box is kept stopped, with its volume and network, and stamped for the claimed run'
        ContainerE2eDocker.containerExists(kept) && !ContainerE2eDocker.containerRunning(kept)
        witness.sweeps.objects().keySet() == ['box', 'guard', 'vol', 'net'].collect {
            "gnomish-${it}-${taskId}-${suffix}".toString()
        } as Set
        def labels = ContainerE2eDocker.factoryLabelsOf(kept).collectEntries { k, v ->
            [(k - 'com.github.oinsio.gnomish.'): v]
        }
        labels.subMap([
            'role',
            'mode',
            'task',
            'instance',
            'epoch'
        ]) ==
        [role: 'main', mode: 'tracked', task: taskId, instance: scope.instanceId().value(), epoch: '7']
        labels['serves']

        and: 'no sweep while the task ran stopped or removed an object of it: each judged them owned'
        witness.sweeps.steps*.name.containsAll([
            'first box',
            'round 1 closed',
            'chain 1 acquired',
            'round 2 open',
            'chain 2 ended'
        ])
        witness.sweeps.touched() == ['parked']
        def running = witness.sweeps.reasons { !it.name.startsWith('parked') }
        OWNED.containsAll(running) && running.containsAll(OWNED - 'under minimum object age')

        and: 'over the parked task it judged nothing unowned: it only stopped the guard the keep left running (row 6)'
        def parked = witness.sweeps.steps.find { it.name == 'parked' }
        parked.before[guard] == 'running' && parked.after == parked.before + [(guard): 'stopped']
        witness.sweeps.reasons {
            it.name.startsWith('parked')
        } == [
            'task awaits a human',
            'task awaits a human, running under no live tenure'
        ] as Set

        and: 'NFR-P1: the box overhead of one attempt — two creations and their disposals — stays under 30 seconds'
        def overhead = witness.millis['open round 2'] + witness.millis['verification box 2'] + witness.millis['chain end 2']
        println "NFR-P1 | box overhead per attempt: ${overhead} ms (round box disposed and created ${witness.millis['open round 2']} ms, " +
                "verification box created ${witness.millis['verification box 2']} ms, disposed ${witness.millis['chain end 2']} ms; " +
                "first box ${witness.millis['first box']} ms)"
        overhead < 30_000
    }
}
