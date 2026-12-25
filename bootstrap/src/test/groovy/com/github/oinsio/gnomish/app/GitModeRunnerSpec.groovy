package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.FakeAgentSupport
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR6, FR7, UX1 of add-git-workflow (task 4.4): {@link GitModeRunner} drives the fresh-run
 * git-mode path — prune, print the branch/worktree banner upfront, create the task branch and
 * worktree via {@code GitTaskRepository#createTask}, run the pipeline against the worktree (not
 * the clone), and clean up on completion.
 */
class GitModeRunnerSpec extends Specification implements BareGitRepoFixture, AppAssemblyFixture {

    @TempDir
    Path tempDir

    Path cloneDir
    RegisteredClone registeredClone

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'my-project')
        Files.createDirectories(cloneDir.resolve('.gnomish'))
        Files.writeString(cloneDir.resolve('.gnomish/instructions.md'), 'build it\n')
        commitAll(cloneDir)
        registeredClone = RegisteredCloneFixture.registered(tempDir.resolve('home'), cloneDir)
    }

    private static StageDefinition stage() {
        new StageDefinition(
                'build', 'purpose', [], [],
                new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
                'instructions.md', [],
                new AutonomyLimits(3), AdvancementMode.AUTO)
    }

    private static PipelineDefinition pipeline() {
        new PipelineDefinition('1', new AutonomyLimits(3), [stage()])
    }

    private static TaskState initialState() {
        StartStates.at('build')
    }

    /**
     * A {@link GitModeRunner} whose gnome is the fake agent playing {@code plain-round} (FR6 of
     * remove-interactive-console), so every round completes without a real agent CLI and no
     * operator dialog is reached — stdin is empty — writing to {@code output}.
     */
    private GitModeRunner newRunner(PrintStream output = System.out) {
        new GitModeRunner(
                newAssembly(new ByteArrayInputStream(new byte[0]), output, FakeAgentSupport.propertiesFor('plain-round')),
                TaskGitFixture.real(), registeredClone, LiveConsoleIO.onStdout())
    }

    private Path expectedWorktree(String taskId) {
        registeredClone.worktrees().resolve(taskId)
    }

    // FR6, FR7, UX1: the banner prints before the pipeline runs, naming the deterministic branch
    // and worktree path. printBanner writes directly to System.out (the process's own console,
    // not the injected dialog console), so this spec redirects System.out itself.
    // Scenario: git/git-task-persistence / The worktree path is shown to the operator
    def "run() prints the branch and worktree banner before the pipeline runs"() {
        given:
        def originalOut = System.out
        def out = new ByteArrayOutputStream()
        System.out = new PrintStream(out, true, 'UTF-8')
        def runner = newRunner()

        when:
        runner.run(new RunOrder(cloneDir, null, pipeline(), false),
                context('PROJ-1'), initialState())

        then:
        def output = out.toString('UTF-8')
        def lines = output.readLines()
        def branchLine = lines.find { it.contains('git mode: branch') }
        def worktreeLine = lines.find { it.contains('git mode: worktree') }
        branchLine != null
        branchLine.contains('gnomish/PROJ-1')
        worktreeLine != null
        worktreeLine.contains(expectedWorktree('PROJ-1').toString())
        lines.indexOf(branchLine) <lines.indexOf(worktreeLine)

        cleanup:
        System.out = originalOut
    }

    // FR7: the branch and worktree are actually created, and the run's changes land in the
    // worktree — the clone's own working copy is never touched
    def "run() creates the branch and worktree, and leaves the clone's working copy untouched"() {
        given:
        def out = new ByteArrayOutputStream()
        def runner = newRunner(new PrintStream(out, true, 'UTF-8'))
        def cloneStatusBefore = gitOutput(cloneDir, 'status', '--porcelain')

        when:
        runner.run(new RunOrder(cloneDir, null, pipeline(), false),
                context('PROJ-2'), initialState())

        then: 'the branch exists'
        gitExitCode(cloneDir, 'rev-parse', '--verify', 'gnomish/PROJ-2') == 0

        and: "the clone's working copy is untouched"
        gitOutput(cloneDir, 'status', '--porcelain') == cloneStatusBefore
    }

    // FR6, FR15/M4: Completed removes the worktree (branch stays, history preserved)
    def "run() removes the worktree once the task completes, branch and history stay"() {
        given:
        def out = new ByteArrayOutputStream()
        def runner = newRunner(new PrintStream(out, true, 'UTF-8'))

        when:
        runner.run(new RunOrder(cloneDir, null, pipeline(), false),
                context('PROJ-3'), initialState())

        then:
        !Files.exists(expectedWorktree('PROJ-3'))
        gitExitCode(cloneDir, 'rev-parse', '--verify', 'gnomish/PROJ-3') == 0
    }

    // FR6: run() prunes stale worktree registrations before creating the task's own worktree — a
    // prior worktree at the same deterministic path, deleted by something other than `git worktree
    // remove` (e.g. an operator's rm -rf), would otherwise collide with a fresh `git worktree add`
    // at that exact path ("missing but already registered worktree") without the prune call.
    def "run() prunes a stale worktree registration left at the same deterministic path"() {
        given: 'a worktree for this exact taskId was registered, then deleted without git worktree remove'
        def worktree = expectedWorktree('PROJ-7')
        Files.createDirectories(worktree.getParent())
        gitExitCode(cloneDir, 'worktree', 'add', worktree.toString(), 'HEAD')
        gitExitCode(cloneDir, 'worktree', 'remove', '--force', worktree.toString())
        assert gitExitCode(cloneDir, 'rev-parse', 'HEAD') == 0

        // Simulate the exact "missing but already registered" state git worktree remove would
        // never itself leave behind, by re-creating the directory-only registration bypassing git.
        gitExitCode(cloneDir, 'worktree', 'add', worktree.toString(), 'HEAD')
        worktree.toFile().deleteDir()
        assert !Files.exists(worktree)

        def runner = newRunner()

        when: 'a fresh run for the same taskId needs the identical worktree path'
        runner.run(new RunOrder(cloneDir, null, pipeline(), false),
                context('PROJ-7'), initialState())

        then: 'the stale registration was pruned first, so the fresh worktree add succeeded'
        noExceptionThrown()
        gitExitCode(cloneDir, 'rev-parse', '--verify', 'gnomish/PROJ-7') == 0
    }

    // FR7: a fresh run whose taskId already has a branch is a usage error, not a silent resume
    def "run() throws UsageException when the task branch already exists"() {
        given:
        gitExitCode(cloneDir, 'branch', 'gnomish/PROJ-4', 'HEAD')
        def runner = newRunner()

        when:
        runner.run(new RunOrder(cloneDir, null, pipeline(), false),
                context('PROJ-4'), initialState())

        then:
        thrown(UsageException)
    }

    // FR12 of fix-torn-pair-read: git keeps no ref below a name that is itself a ref, so a branch
    // called `gnomish` stops every task branch. The operator is told that, and is not sent to
    // another task id, which would be refused the same way.
    def "run() names git's reason, and no existing branch, when git refuses to create the task branch"() {
        given:
        gitOutput(cloneDir, 'branch', 'gnomish')
        def runner = newRunner()

        when:
        runner.run(new RunOrder(cloneDir, null, pipeline(), false),
                context('PROJ-8'), initialState())

        then:
        def failed = thrown(UsageException)
        failed.message.contains("the git branch exited 128: ")
        failed.message.contains("'refs/heads/gnomish'")
        !failed.message.contains('branch "gnomish/PROJ-8" already exists')
        failed.message.endsWith('For any other reason another --task-id or --base does not help: repair what the reason names.')
    }

    // FR7, design D7: an unresolved --base is a usage error, not a resumable condition
    def "run() throws UsageException when --base does not resolve"() {
        given:
        def runner = newRunner()

        when:
        runner.run(new RunOrder(cloneDir, 'does-not-exist', pipeline(), false),
                context('PROJ-5'), initialState())

        then:
        thrown(UsageException)

        and: 'no branch was created for the failed attempt'
        gitExitCode(cloneDir, 'rev-parse', '--verify', 'gnomish/PROJ-5') != 0
    }

    // FR6, FR8, task 4.7: a broken durability guarantee (round-boundary violation, design D12) is
    // recorded as an Aborted outcome through GitTaskRepository, and the worktree is kept
    // unconditionally for forensics (design D6) rather than removed.
    // Scenario: git/git-task-persistence / A boundary violation keeps its evidence
    // Scenario: git/git-task-persistence / History rewrite aborts
    def "run() records an Aborted outcome and keeps the worktree when the round-boundary protocol is violated"() {
        given: 'the deterministic worktree path is pre-registered on the wrong branch — a stand-in'
        and: 'for a gnome that checked out another branch, which GitAttemptPersistence must catch'
        def taskId = 'PROJ-6'
        def worktree = expectedWorktree(taskId)
        Files.createDirectories(worktree.getParent())
        gitExitCode(cloneDir, 'worktree', 'add', '-b', 'not-the-task-branch', worktree.toString())
        def runner = newRunner()

        when:
        runner.run(new RunOrder(cloneDir, null, pipeline(), false),
                context(taskId), initialState())

        then:
        def ex = thrown(AbortedException)
        ex.outcome() != null

        and: 'the outcome is durably recorded on the task branch, with its register — the closing commit'
        and: 'lands there whatever branch the worktree was left on (design D13 of tighten-spec-contract)'
        def taskJson = gitOutput(cloneDir, 'show', 'gnomish/PROJ-6:.gnomish-task/task.json')
        gitOutput(cloneDir, 'rev-parse', 'refs/gnomish-factory/PROJ-6') == gitOutput(cloneDir, 'rev-parse', 'gnomish/PROJ-6')
        taskJson.contains('"aborted"')

        and: 'the worktree is kept, unconditionally, for forensics'
        Files.isDirectory(worktree)
    }
}
