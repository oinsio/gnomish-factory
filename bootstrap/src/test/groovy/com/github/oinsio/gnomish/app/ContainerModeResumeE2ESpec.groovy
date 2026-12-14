package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.FactoryProperties
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.EnvironmentRoundSnapshot
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.adapter.git.state.StateJsonDto
import com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonDto
import com.github.oinsio.gnomish.adapter.git.state.TaskJsonMapper
import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.e2e.gitea.GiteaContainerFixture
import com.github.oinsio.gnomish.sandbox.AdapterBinding
import com.github.oinsio.gnomish.sandbox.BindingNames
import com.github.oinsio.gnomish.sandbox.CapabilityPassport
import com.github.oinsio.gnomish.sandbox.ExecCommand
import com.github.oinsio.gnomish.sandbox.SandboxProperties
import com.github.oinsio.gnomish.sandbox.StderrPolicy
import com.github.oinsio.gnomish.sandbox.environment.EnvironmentSelfCheck
import com.github.oinsio.gnomish.sandbox.environment.GuardImageAvailability
import com.github.oinsio.gnomish.sandbox.environment.OwnershipMode
import com.github.oinsio.gnomish.testfixtures.TestLaws
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.TimeUnit
import spock.lang.AutoCleanup
import spock.lang.IgnoreIf
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * M4, FR21, FR23 of add-sandbox-core (task 9.4): a sandboxed task interrupted
 * mid-flight is resumed by a second factory instance from the branch alone —
 * the kept box is reattached, uncommitted leftovers are salvaged in-box, a
 * pending decision request is recovered from the branch, and a task killed
 * between the snapshot and state commits re-verifies its attempt commit
 * without an agent re-run and without burning the attempt.
 *
 * <p>"Second instance" = a freshly constructed {@link ContainerResumeRunner}
 * with fresh collaborators over the same clone: instance state lives only in
 * the tracker and the task branch by design, so new objects are the honest
 * equivalent of a new process (the cross-clone leg is host-mode
 * {@code GiteaCrossInstanceResumeE2ESpec}'s concern and is mode-independent).
 *
 * <p>Implements M4, FR6, FR21, FR23 of add-sandbox-core.
 */
@Timeout(value = 420, unit = TimeUnit.SECONDS)
@IgnoreIf(
value = {
    !GuardImageAvailability.available()
},
reason = 'Docker daemon or guard image unavailable — Docker is a dev/CI prerequisite for the container E2E layer')
class ContainerModeResumeE2ESpec extends Specification implements BareGitRepoFixture, AppAssemblyFixture {

    @Shared
    @AutoCleanup('stop')
    GiteaContainerFixture gitea = new GiteaContainerFixture()

    @TempDir
    Path tempDir

    Path cloneDir
    def gitRunner = new GitProcessRunner()
    String taskId

    // Wired per feature, so it gets its own repository — see GiteaContainerFixture's sharing rule.
    String originUrl

    def setupSpec() {
        gitea.start()
    }

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'resume-project')
        Files.createDirectories(cloneDir.resolve('.gnomish'))
        Files.writeString(cloneDir.resolve('.gnomish/instructions.md'), 'build it\n')
        commitAll(cloneDir)
        originUrl = gitea.createRepository("resume-${System.nanoTime()}")
        addRemote(cloneDir, 'origin', originUrl)
        gitOutput(cloneDir, 'push', 'origin', 'HEAD:refs/heads/main')
    }

    def cleanup() {
        if (taskId != null) {
            ContainerE2eDocker.removeTaskObjects(taskId)
        }
    }

    private static StageDefinition stage() {
        new StageDefinition(
                'work', 'purpose', [], [],
                new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
                'instructions.md',
                [
                    VerifyChecks.builtin('files_exist', [files: ['output.txt']])
                ],
                new AutonomyLimits(3), AdvancementMode.AUTO)
    }

    private static PipelineDefinition pipeline() {
        new PipelineDefinition('1', new AutonomyLimits(3), [stage()])
    }

    private static SandboxProperties sandbox(String scenario) {
        new SandboxProperties(FakeAgentSandboxImage.ensureBuilt(scenario), null, null, null, [], false, null, null, null, null, null, null)
    }

    // M4 + FR23: instance one is killed at its escalation, before the park is recorded — the pending decision request
    // rides the snapshot commit to the remote; instance two resumes from the branch alone. The
    // kept box, which a planted leftover left running, is stopped, its leftover salvaged through a
    // helper over its volume (design D20 of harden-verification-integrity), and the box disposed;
    // the resumed round runs in a box created from a tip that carries the salvage, and completes.
    // Scenario: executor/agent-executor / Pending decision survives factory death
    // Scenario: executor/agent-executor / Round in a container speaks the same protocol
    // Scenario: sandbox/execution-environment / A surviving box is read, not run in
    def "a second instance resumes a killed task: kept box salvaged through a helper, decision on the branch"() {
        given:
        taskId = "CTN-RES-${System.nanoTime() % 100000}"
        def sandboxProps = sandbox('decision-then-plain')
        def factoryProps = testProperties(agentCliBinary: FakeAgentSandboxImage.BINARY)
        def context = new TaskContext(taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body'), List.<Decision> of())

        when: 'instance one escalates and is killed before its park outcome commit (the interrupted-run shape)'
        def gitOne = TaskGitFixture.real()
        def instanceOne = new ContainerGitModeRunner(
                newAssembly(new ByteArrayInputStream(new byte[0]), System.out, factoryProps), gitOne,
                RunKills.killedBeforeParkRecord(ContainerSupportFixture.real(gitOne.epochs(), sandboxProps, factoryProps)),
                LiveConsoleIO.onStdout())
        instanceOne.run(new RunOrder(cloneDir, null, pipeline(), false), context, TaskState.atStageStart('work'))

        then: 'the kill ended the run'
        thrown(RunKills.SimulatedKill)

        and: 'the kept box is stopped, volume and network retained (keep semantics)'
        def boxName = ContainerE2eDocker.named('box', taskId)
        ContainerE2eDocker.containerExists(boxName)
        !ContainerE2eDocker.containerRunning(boxName)

        and: 'the pending decision request rode the snapshot commit into the branch (FR23)'
        // FR13 of make-checkpoint-gate-durable (design D10, task 7.6): the request is named by the
        //     round token its snapshot subject carries — matched by that token, never a spelled name
        def branch = "gnomish/${taskId}"
        def snapshotSubject = gitOutput(cloneDir, 'log', branch, '-1', '--format=%s', '--grep',
                '^gnomish: snapshot work#0 ')
        def roundToken = snapshotSubject.substring('gnomish: snapshot work#0 '.length())
        roundToken ==~ /[0-9a-f]{40,64}/
        gitOutput(cloneDir, 'ls-tree', '-r', '--name-only', branch).readLines().findAll {
            it.startsWith('.gnomish-task/decisions/')
        } == [
            ".gnomish-task/decisions/work-a0-${roundToken}.json".toString()
        ]

        when: 'a leftover is planted in the kept box (the uncommitted tail of a dead round), which the plant leaves running'
        ContainerE2eDocker.start(boxName)
        ContainerE2eDocker.execInBox(boxName, 'cd /gnomish/work && echo leftover > leftover.txt')
        assert ContainerE2eDocker.containerRunning(boxName)

        and: 'a second instance resumes from the branch alone'
        def resumeGit = TaskGitFixture.real()
        new ContainerResumeRunner(newAssembly(factoryProps), resumeGit, 'taskId',
                ContainerSupportFixture.real(resumeGit.epochs(), sandboxProps, factoryProps))
                .run(new RunOrder(cloneDir, null, pipeline(), false),
                taskId, null)

        then: 'FR6, FR2 of make-checkpoint-gate-durable (design D3): the question the dead run never parked is re-raised from the round record and parked now'
        def reparked = thrown(RunParkedException)
        (reparked.outcome() as TaskOutcome.Escalated).report() instanceof EscalationReport.DecisionNeeded

        and: 'the leftover was salvaged through a helper and harvested before the engine re-raised it (FR6, D20)'
        def salvageSha = gitOutput(cloneDir, 'log', branch, '--format=%H', '--grep',
                '^gnomish: salvage$')
        salvageSha
        gitOutput(cloneDir, 'ls-tree', '-r', '--name-only', salvageSha).contains('leftover.txt')

        and: 'the kept box was disposed, never entered again, and no helper is left; the re-park kept a box of its own'
        !ContainerE2eDocker.containerExists(boxName)
        ContainerE2eDocker.taskObjects(taskId).every {
            !it.startsWith('gnomish-salvage-')
        }
        ContainerE2eDocker.named('box', taskId) != boxName

        when: 'the operator answers the re-raised question (the gnome, past its first attempt, plays a plain round)'
        def answerGit = TaskGitFixture.real()
        def parkTip = gitOutput(cloneDir, 'rev-parse', branch)
        new ContainerResumeRunner(newAssembly(factoryProps), answerGit, 'taskId',
                ContainerSupportFixture.real(answerGit.epochs(), sandboxProps, factoryProps))
                .run(new RunOrder(cloneDir, null, pipeline(), false),
                taskId, 'use the default')

        then: 'FR7 of make-checkpoint-gate-durable: the continuation landed exactly one lifecycle commit — the decision — before its round'
        def continued = gitOutput(cloneDir, 'log', '--reverse', '--format=%s', "${parkTip}..${branch}").readLines()
        continued.first() == 'gnomish: task resumed'
        continued.count {
            it.startsWith('gnomish: task ') && it != 'gnomish: task completed'
        } == 1

        and: 'the task completed: cleaned tip with the work present, environment disposed'
        def tipTree = gitOutput(cloneDir, 'ls-tree', '-r', '--name-only', branch)
        tipTree.contains('output.txt')
        !tipTree.contains('.gnomish-task/')
        ContainerE2eDocker.taskObjects(taskId).isEmpty()

        and: 'the completed branch reached the real remote'
        def freshClone = tempDir.resolve('fresh-verify-clone')
        seedClone(tempDir, originUrl, freshClone) == freshClone
        fetchFromOrigin(freshClone, "refs/heads/${branch}:refs/remotes/origin/${branch}").exitCode() == 0
    }

    // FR21/D15: killed between the snapshot and state commits — resume classifies the tip as an
    // interrupted verification, re-verifies exactly that attempt commit with NO agent re-run
    // (the baked scenario would poison the run if the agent executed), and burns no attempt.
    // Scenario: git/git-task-persistence / Interrupted verification resumes without burning an attempt
    // Scenario: executor/agent-executor / Pending decision survives factory death
    def "a task killed between snapshot and state commit re-verifies without an agent re-run"() {
        given: 'a created task whose round completed in-box up to the snapshot, but never recorded state'
        taskId = "CTN-SNAP-${System.nanoTime() % 100000}"
        // garbage-output: if the resumed run re-executed the agent, the round would fail as an
        // infrastructure failure and the task could not complete — completion proves the skip.
        def sandboxProps = sandbox('garbage-output')
        def factoryProps = testProperties(agentCliBinary: FakeAgentSandboxImage.BINARY)
        // No check provider is configured in this spec, so the SPI-declared check-credential set
        // the composition root resolves (FR17, D11 of add-plugin-architecture) is empty.
        def support = ContainerSupportFixture.direct(cloneDir, taskId, sandboxProps,
                new FactoryProperties(null, null, null, null), OwnershipMode.MANUAL, ClaimEpochSource.NONE)
        support.taskRepository().createTask(new TaskContext(taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body'), List.<Decision> of()), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), TaskState.atStageStart('work'))

        and: 'the interrupted round: work written and snapshot-committed in-box, then the factory died'
        def environment = support.roundBox().first(TestLaws.empty())
        def handle = environment.exec(new ExecCommand([
            'sh',
            '-c',
            'echo done > output.txt'
        ], [:], null, StderrPolicy.MERGED))
        handle.output().stream().readAllBytes()
        assert handle.waitForExit() == 0
        // The round opened on the current tip: that tip is the token its snapshot subject names
        // (design D10 of make-checkpoint-gate-durable), opened as SandboxRoundEnvironmentSource
        // would open it.
        def rounds = new CurrentRound()
        def openTip = gitOutput(cloneDir, 'rev-parse', TaskIdSanitizer.branchName(taskId)).trim()
        rounds.open(RoundToken.of(openTip))
        def snapshot = new EnvironmentRoundSnapshot(environment, gitRunner, cloneDir, rounds)
                .snapshot(taskId, 'work', 0, RoundClose.VERIFIABLE)
        support.keepStopped()

        when: 'a second instance resumes'
        def resumeGit = TaskGitFixture.real()
        new ContainerResumeRunner(newAssembly(factoryProps), resumeGit, 'taskId',
                ContainerSupportFixture.real(resumeGit.epochs(), sandboxProps, factoryProps))
                .run(new RunOrder(cloneDir, null, pipeline(), false),
                taskId, null)

        then: 'the task completed — verification judged the harvested attempt commit, no agent ran'
        def branch = "gnomish/${taskId}"
        def tipTree = gitOutput(cloneDir, 'ls-tree', '-r', '--name-only', branch)
        tipTree.contains('output.txt')
        !tipTree.contains('.gnomish-task/')

        and: 'exactly one round was recorded — the interrupted one, no attempt burned (FR21)'
        def stateShas = gitOutput(cloneDir, 'log', branch, '--format=%H', '--grep',
                '^gnomish: round work#0$').readLines().findAll {
                    !it.isBlank()
                }
        stateShas.size() == 1
        gitOutput(cloneDir, 'log', branch, '--grep', '^gnomish: round work#1$', '--format=%H')
                .isEmpty()

        and: 'the resumed state commit sits on the snapshot whose recorded token the persistence judged it by'
        // FR13, FR15 of make-checkpoint-gate-durable (task 7.4): the resumed round's carve-out and
        //     diff base are the snapshot subject's token, restored into the cell, never a re-read tip
        gitOutput(cloneDir, 'rev-parse', stateShas[0] + '^') == snapshot
        gitOutput(cloneDir, 'log', '-1', '--format=%s', snapshot) == 'gnomish: snapshot work#0 ' + openTip
    }

    // FR17 of make-checkpoint-gate-durable (design D11, task 8.3); design D20 of
    //     harden-verification-integrity; D4, D6, D10, D16 of fix-egress-denial-channel: a box is
    //     never entered again, so the resumed round runs against a NEW guard. Round 0's gnome is
    //     refused one destination, and round 0's state commit records that denial, identified by
    //     the start of round 0's guard (D4). The resume reads the kept guard from its beginning, as
    //     its box is settled and disposed, and merges what it holds by identity against the tip
    //     (D16): every denial it holds is already recorded, so the merge keeps nothing and no
    //     denials commit lands. The next round reads its own guard from its beginning and reports
    //     only the refusal its own gnome made, never round 0's again. The self-check's probe,
    //     which every box's guard refuses once, is no finding in either round (D6).
    // Scenario: sandbox/sandbox-egress / A new box's source is read from its beginning
    // Scenario: sandbox/sandbox-egress / A kept guard is read without a position
    def "a resume reads the kept guard from its beginning, and the next round reports only its own box's denials"() {
        given: 'a gnome refused one destination in each round, whose first round produces nothing (files_exist fails) and whose second completes'
        taskId = "CTN-DEN-${System.nanoTime() % 100000}"
        def sandboxProps = sandbox('denied-then-denied-plain')
        def factoryProps = testProperties(agentCliBinary: FakeAgentSandboxImage.BINARY)
        def context = new TaskContext(taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body'), List.<Decision> of())
        def branch = "gnomish/${taskId}"

        when: 'instance one plays round 0 and dies right after its state commit'
        def gitOne = TaskGitFixture.real()
        new ContainerGitModeRunner(
                newAssembly(new ByteArrayInputStream(new byte[0]), System.out, factoryProps), gitOne,
                RunKills.killedAfterFirstRoundRecord(ContainerSupportFixture.real(gitOne.epochs(), sandboxProps, factoryProps)),
                LiveConsoleIO.onStdout())
                .run(new RunOrder(cloneDir, null, pipeline(), false), context, TaskState.atStageStart('work'))

        then: 'the kill ended the run, and round 0\'s box and guard are kept'
        thrown(RunKills.SimulatedKill)
        def guardName = ContainerE2eDocker.named('guard', taskId)
        ContainerE2eDocker.containerExists(guardName)

        and: 'round 0\'s state commit recorded its gnome\'s one refusal, and not the probe, identified by its guard\'s start'
        def roundZero = roundState(branch, '--reverse')
        def reported = roundZero.attempts().last().denials()
        reported.size() == 1
        reported[0].message().contains('round-zero.denied.example.invalid')
        !reported[0].message().contains(EnvironmentSelfCheck.DENIED_PROBE_HOST)
        def startZero = reported[0].identity().source()
        startZero ==~ /[0-9a-f]{32}/

        when: 'a second instance resumes the interrupted visit, settling the kept box first'
        def resumeGit = TaskGitFixture.real()
        new ContainerResumeRunner(newAssembly(factoryProps), resumeGit, 'taskId',
                ContainerSupportFixture.real(resumeGit.epochs(), sandboxProps, factoryProps))
                .run(new RunOrder(cloneDir, null, pipeline(), false), taskId, null)

        then: 'the next round ran against a guard of its own box; the kept box and its guard are gone'
        def roundOne = roundState(branch)
        roundOne.attempts().size() == 2
        !ContainerE2eDocker.containerExists(guardName)

        and: 'its denials are its own gnome\'s refusal, read from its own guard\'s beginning, never round 0\'s'
        def next = roundOne.attempts().last().denials()
        next.size() == 1
        next[0].message().contains('round-one.denied.example.invalid')
        def startOne = next[0].identity().source()
        startOne ==~ /[0-9a-f]{32}/
        startOne != startZero
        next*.identity().disjoint(reported*.identity())

        and: 'D16: the kept guard\'s denial is recorded once, in round 0\'s attempt, so the settlement wrote no denials commit'
        roundOne.attempts().first().denials()*.identity() == reported*.identity()
        gitOutput(cloneDir, 'log', branch, '--format=%H', '--grep', '^gnomish: task interrupted-denials$').isBlank()
        def everyRecorded = roundOne.attempts().collectMany {
            it.denials()*.identity()
        } + taskJson(branch).interruptedRoundDenials()*.identity()
        everyRecorded.count {
            it == reported[0].identity()
        } == 1
    }

    /** The newest {@code task.json} on {@code branch}: the last one the branch carried before a completed task's cleanup removed it. */
    private TaskJsonDto taskJson(String branch) {
        def sha = gitOutput(cloneDir, 'log', branch, '--format=%H').readLines().find {
            gitOutput(cloneDir, 'ls-tree', '--name-only', it, '.gnomish-task/task.json').trim() == '.gnomish-task/task.json'
        }
        TaskJsonMapper.readDto(UntrustedText.branchDocument(gitOutput(cloneDir, 'show', "${sha}:.gnomish-task/task.json")))
    }

    /** The {@code state.json} of the newest round commit on {@code branch} — or the oldest, given {@code --reverse}. */
    private StateJsonDto roundState(String branch, String... order) {
        def args = [
            'log',
            *order,
            branch,
            '--format=%H',
            '--grep',
            '^gnomish: round work#'
        ] as String[]
        def sha = gitOutput(cloneDir, args).readLines().first()
        StateJsonMapper.readDto(UntrustedText.branchDocument(gitOutput(cloneDir, 'show', "${sha}:.gnomish-task/state.json")))
    }
}
