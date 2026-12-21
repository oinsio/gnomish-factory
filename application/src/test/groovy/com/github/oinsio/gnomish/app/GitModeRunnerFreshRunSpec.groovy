package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.git.TaskWorktreePath
import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.console.fake.ScriptedConsoleIO
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.HostGitRounds
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.git.TaskWorktreeGit
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.Verdict
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR6, FR7, UX1 of add-git-workflow: {@code gnomish run --git} on a FRESH task. Four facts belong
 * to this runner and to nothing below it — run-start hygiene before anything is created, the
 * operator-facing banner naming where the work will live (printed BEFORE the pipeline runs, since
 * its whole purpose is to tell an operator where to look while it runs), the deterministic
 * branch/worktree names, and the terminal record-and-dispose.
 *
 * <p>Driven through ports only (design D13(c) of split-into-modules), over a real
 * {@code RunnerOutcomeLoop} and {@code Engine} on the domain's scripted engine-port fakes. Named
 * for the fresh run so it does not collide with the composition root's own {@code
 * GitModeRunnerSpec}, which drives the same class against a real git clone.
 *
 * <p>Added by task 8.7 of split-into-modules.
 */
class GitModeRunnerFreshRunSpec extends Specification implements RunChainFakes, StdoutCaptureFixture {

    /** Every round cell the run preparation handed the store's persistence (design D22). */
    List cellsHanded = []

    @TempDir
    Path tempDir

    Path cloneDir
    RegisteredClone registeredClone

    TaskLifecycleStore lifecycleStore = Mock(TaskLifecycleStore)
    TaskBranchGit branches = Mock(TaskBranchGit)
    TaskWorktreeGit worktrees = Mock(TaskWorktreeGit)
    TaskStoreGit store = Stub(TaskStoreGit)

    def setup() {
        cloneDir = tempDir.resolve('my-project')
        registeredClone = RegisteredCloneFixture.unregistered(tempDir.resolve('home'), cloneDir)
        Files.createDirectories(cloneDir)
        Files.createDirectories(TaskWorktreePath.resolve(registeredClone, 'PROJ-1'))
        store.taskRepository(_) >> lifecycleStore
        store.attemptPersistence(_, _, _) >> { args ->
            cellsHanded << args[2]; persistence
        }
        store.readRecordedState(_, _) >> { stateRead.call() }
    }

    private static TaskContext context(String taskId = 'PROJ-1') {
        new TaskContext(taskId, UntrustedText.tracker('title'), UntrustedText.tracker('body'), List.<Decision> of())
    }

    ScriptedExecutor executor = new ScriptedExecutor([completedRound()])

    /** Assignable, since setup() stubs the port once: the abort scenario swaps in a breaking one. */
    InMemoryAttemptPersistence persistence = new InMemoryAttemptPersistence()

    /**
     * What the terminal state.json read at the tip answers — assignable for the same reason, so the
     * impossible-state scenario can empty it (FR1 of fix-envelope-medium).
     */
    Closure<Optional<TaskState>> stateRead = {
        Optional.of(StartStates.at('build'))
    }

    private GitModeRunner runner() {
        new GitModeRunner(
                assemblyRunningLoop(executor), new TaskGit(store, branches, worktrees, new ClaimEpochBook()),
                registeredClone, liveConsole())
    }

    // FR1, FR3 of wire-host-mid-round-push (design D3): the fresh git-mode host run attaches the
    // TaskGit bundle's own mid-round push decoration to the run assembly — the operator instance
    // the composition root put on the bundle is exactly what reaches withHostGitPush.
    def "attaches the task-git mid-round push decoration to the run assembly"() {
        given:
        def attached = []
        HostGitRounds marker = Stub(HostGitRounds)
        def runner = new GitModeRunner(
                assemblyRunningLoop(executor, new ScriptedConsoleIO(), new Verdict.Pass(null, []), attached),
                new TaskGit(store, branches, worktrees, marker, new ClaimEpochBook()), registeredClone, liveConsole())

        when:
        runner.run(new RunOrder(cloneDir, null, completingPipeline(), false),
                context(), StartStates.at('build'))

        then:
        attached.size() == 1
        attached[0][0].is(marker)

        and: 'the run\'s one round cell reaches both the decoration and the persistence (design D22 of migrate-verify-to-executor-contract)'
        cellsHanded.size() == 1
        attached[0][1].rounds().is(cellsHanded[0])
        attached[0][1].pending() == null
    }

    private String runCapturingStdout(String base = null) {
        def originalOut = System.out
        def captured = new ByteArrayOutputStream()
        System.out = new PrintStream(captured, true, 'UTF-8')
        try {
            runner().run(new RunOrder(cloneDir, base, completingPipeline(), false),
                    context(), StartStates.at('build'))
        } finally {
            System.out = originalOut
        }
        captured.toString('UTF-8')
    }

    // UX1 "the operator always knows where the work lives": both banner lines are printed, they
    // name the deterministic branch and worktree, and the branch line comes first.
    def "prints the branch and worktree banner naming where the work will live"() {
        when:
        def output = runCapturingStdout()

        then:
        def lines = output.readLines()
        def branchLine = lines.find { it.contains('git mode: branch') }
        def worktreeLine = lines.find { it.contains('git mode: worktree') }
        branchLine.contains('gnomish/PROJ-1')
        worktreeLine.contains(TaskWorktreePath.resolve(registeredClone, 'PROJ-1').toString())
        lines.indexOf(branchLine) <lines.indexOf(worktreeLine)
    }

    // FR6, FR7: the run-start hygiene, the single creation, and the terminal boundary. Hygiene runs
    // BEFORE the task is created — a stale worktree registration or a live hook left in place would
    // otherwise apply to the branch this run is about to make.
    // Scenario: git/git-task-persistence / Runner start prunes worktrees and sweeps orphans
    def "checks the ref backend and prunes before creating the task, then records and disposes at the end"() {
        when:
        runCapturingStdout()

        then: 'FR6: the clone\'s ref backend is checked before anything is written to it (design D13 of tighten-spec-contract, as amended 2026-10-13)'
        1 * branches.requireRefFormat(cloneDir)

        then: 'run-start hygiene runs before anything is created (FR17, design D11)'
        1 * worktrees.pruneWorktrees(cloneDir)

        then:
        1 * lifecycleStore.createTask({
            it.taskId() == 'PROJ-1'
        }, LAW_COMMIT, new BasePin('HEAD', null, BaseRule.LOCAL_HEAD), _)
        1 * lifecycleStore.apply('PROJ-1', {
            EndCommands.ends(it, RecordedOutcome.Completed, TrackerWrite.OWED)
        })
        1 * worktrees.cleanUp(cloneDir, _, _ as TaskOutcome.Completed)

        and: 'the pipeline really ran against the worktree — the recorded outcome is not a no-op'
        executor.requests.size() == 1
    }

    // FR6, FR15, design D7: the branch always starts at the peeled law commit, and the resolved ref
    // — the raw --base, or the clone's HEAD when there is none — travels beside it as the pin.
    // Scenario: git/git-task-persistence / The law and the pin guard bind from the pinned SHA
    def "starts the branch at the law commit and pins the resolved ref (#base)"() {
        when:
        runCapturingStdout(base)

        then:
        1 * lifecycleStore.createTask(_, LAW_COMMIT, new BasePin(expected, null, expectedRule), _)

        where:
        base || expected | expectedRule
        null || 'HEAD' | BaseRule.LOCAL_HEAD
        'release/1.2' || 'release/1.2' | BaseRule.EXPLICIT_ARGUMENT
    }

    // FR6, FR8: an ABORTED run is still a terminal boundary — the outcome is recorded and the
    // worktree disposed of by the same pair as a completed one (which keeps it, for forensics)
    // — and only then is the abort re-thrown, so the exit code still reflects the failure.
    // FR1, design D2 of fix-envelope-medium: the engine's last persist committed this terminal
    //     state moments earlier, so an empty read at the worktree's HEAD is an invariant violation,
    //     not a shape to route on — reported as the application's own impossible-state error rather
    //     than recorded as a completion with a fabricated state.
    def "FR1: the terminal readback reports an impossible state when the tip carries no envelope"() {
        given:
        stateRead = { Optional.<TaskState> empty() }

        when:
        runCapturingStdout()

        then:
        def ex = thrown(InternalErrorException)
        ex.message.contains('PROJ-1')
        ex.message.contains('absent at HEAD')

        and: 'nothing was recorded from a state the branch never carried'
        0 * lifecycleStore.apply('PROJ-1', {
            EndCommands.ends(it, RecordedOutcome.Completed, TrackerWrite.OWED)
        })
    }

    def "records and disposes on an aborted run before rethrowing"() {
        given: 'persistence that breaks on its first write, which is what aborts the engine'
        persistence = new InMemoryAttemptPersistence(failOnCall: 1)

        when:
        runCapturingStdout()

        then:
        1 * lifecycleStore.apply('PROJ-1', {
            EndCommands.ends(it, RecordedOutcome.Aborted, TrackerWrite.OWED)
        })
        1 * worktrees.cleanUp(cloneDir, _, _ as TaskOutcome.Aborted)

        and:
        thrown(AbortedException)
    }

    // FR1, FR10 of make-run-headless (design D8): a fresh run that stops records the park — the
    // worktree kept by the outcome-driven disposal, no tracker write owed — and leaves by its outcome
    // with the return path naming the clone and the task.
    def "records the park of a run that escalates and exits by it"() {
        given:
        def runner = new GitModeRunner(
                assemblyRunningLoop(executor, new ScriptedConsoleIO(), new Verdict.Fail([])),
                new TaskGit(store, branches, worktrees, new ClaimEpochBook()), registeredClone, liveConsole())

        when:
        runner.run(new RunOrder(cloneDir, null, completingPipeline(), false), context(), StartStates.at('build'))

        then:
        def stop = thrown(RunParkedException)
        !stop.checkpoint()
        stop.stopRecord().contains("--dir=${cloneDir} --resume=PROJ-1")

        and:
        1 * lifecycleStore.apply('PROJ-1', {
            EndCommands.ends(it, RecordedOutcome.Escalated, TrackerWrite.NONE)
        })
        0 * lifecycleStore.confirmTerminalWrite(_)
        0 * lifecycleStore.finishCleanup(_)
        1 * worktrees.cleanUp(cloneDir, _, _ as TaskOutcome.Escalated)
    }
}
