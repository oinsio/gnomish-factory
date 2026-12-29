package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.ServeProperties
import com.github.oinsio.gnomish.adapter.git.BareGitRepoFixture
import com.github.oinsio.gnomish.adapter.git.GitOperatorAdmission
import com.github.oinsio.gnomish.adapter.git.GitProcessRunner
import com.github.oinsio.gnomish.adapter.git.GitTaskRepository
import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.adapter.pipeline.TrackerValidatorStub
import com.github.oinsio.gnomish.adapter.tracker.FixedTrackerAdapterFactory
import com.github.oinsio.gnomish.app.port.console.fake.ScriptedConsoleIO
import com.github.oinsio.gnomish.app.port.run.BoxCondition
import com.github.oinsio.gnomish.app.port.run.BoxInventory
import com.github.oinsio.gnomish.app.port.run.InventoriedBox
import com.github.oinsio.gnomish.app.port.secrets.fake.MapSecretsProvider
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.app.serve.FeedAutomaton
import com.github.oinsio.gnomish.app.serve.SandboxLifecyclePass
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.time.TimeEquipment
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import org.springframework.boot.DefaultApplicationArguments
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR13, FR14 of add-git-workflow; FR9 of add-tracker-port (task 5.13); FR2 of add-factory-serve
 * (task 5.1): {@link SubcommandDispatch} routes {@code status}/{@code usage}/{@code take}/{@code
 * serve} to their dedicated commands and reports back that the invocation was handled, leaving
 * the {@code run} subcommand (explicit or implicit) for {@link ManualRunRunner}'s own flow.
 *
 * <p>{@link StatusCommand}/{@link UsageCommand}/{@link TakeCommand}/{@link ServeCommand} are
 * {@code final} (project convention) and this codebase has no Mockito, so real instances are used
 * and dispatch is proven by which command's own observable behavior actually ran (a distinct
 * exception/stdout each), rather than by mocking.
 */
class SubcommandDispatchSpec extends Specification implements BareGitRepoFixture, AppAssemblyFixture {

    /**
     * The dispatch graph's one time equipment, the root's own (FR21 of
     * supervise-daemon-loops-and-embed-dashboard): the serve feature drives a real serve startup
     * whose threads must really wait, and every command in the graph reads the same source.
     */
    private final TimeEquipment time = rootTimeEquipment()

    @TempDir
    Path projectDir

    @TempDir
    Path homeDir

    private TakeCommand newTakeCommand() {
        TakeCommands.of(
                newAssembly(new ByteArrayInputStream(new byte[0]), System.out, testProperties(), time), TaskGitFixture.real(),
                registeredClone(), 'taskId', testProperties(), new TrackerWiring([:], MapSecretsProvider.NONE, TrackerValidatorStub.acceptingGithubSource(), VirtualTimeEquipment.create()), SandboxLifecyclePass.NONE, ContainerTakeSupportFixture.hostOnly())
    }

    /**
     * The clone the project-scoped commands work in: its serve directory (FR10) and worktree folder
     * (FR9 of add-project-registry). Built directly, since {@code projectDir} becomes a git working
     * tree only inside the features that need one.
     */
    private RegisteredClone registeredClone() {
        RegisteredCloneFixture.unregistered(homeDir, projectDir)
    }

    private ServeCommand newServeCommand() {
        ServeCommands.of(
                newAssembly(new ByteArrayInputStream(new byte[0]), System.out, testProperties(), time), TaskGitFixture.real(),
                registeredClone(), 'taskId',
                testProperties(), new ServeProperties(0, null, null, null, null, null, null, null, null, null), new TrackerWiring([:], MapSecretsProvider.NONE, TrackerValidatorStub.acceptingGithubSource(), VirtualTimeEquipment.create()),
                { FeedAutomaton automaton -> } as FeedAutomatonStarter, SandboxLifecyclePass.NONE,
                ContainerTakeSupportFixture.hostOnly(), LiveConsoleIO.onStderr())
    }

    private BoardCommand newBoardCommand() {
        new BoardCommand(time.clock(), testProperties(), RegisteredCloneFixture.scope(registeredClone()),
                new TrackerWiring([:], MapSecretsProvider.NONE, TrackerValidatorStub.acceptingGithubSource(), VirtualTimeEquipment.create()), LiveConsoleIO.onStdout())
    }

    private DashboardCommand newDashboardCommand() {
        new DashboardCommand(time, RegisteredCloneFixture.scope(registeredClone()),
                testProperties(), new TrackerWiring([:], MapSecretsProvider.NONE, TrackerValidatorStub.acceptingGithubSource(), VirtualTimeEquipment.create()))
    }

    def statusCommand = new StatusCommand(
    TaskGitFixture.realClaimless(), RegisteredCloneFixture.lazyScope {
        registeredClone()
    }, LiveConsoleIO.onStdout(), TrackerValidatorStub.plainSource())

    def usageCommand = new UsageCommand(TaskGitFixture.realClaimless(), RegisteredCloneFixture.lazyScope {
        registeredClone()
    }, LiveConsoleIO.onStdout(), new VirtualClock())

    def admitCommand = new AdmitCommand(TaskGitFixture.realClaimless(),
    new GitOperatorAdmission(new GitProcessRunner(), new VirtualClock()), RegisteredCloneFixture.lazyScope {
        registeredClone()
    }, LiveConsoleIO.onStdout())

    /** The box inventory {@code boxes} reads: one stopped box of one project. */
    def boxInventory = Stub(BoxInventory) {
        list(_) >> [
            new InventoriedBox('p1', 't1', 'tracked', 'main', BoxCondition.STOPPED, ['gnomish-vol-t1-a1'], null)
        ]
    }

    def boxesConsole = new ScriptedConsoleIO()

    def dispatch = new SubcommandDispatch(
    new ReportCommands(statusCommand, usageCommand, newBoardCommand(), newDashboardCommand()),
    admitCommand, new BoxesCommand(boxInventory, boxesConsole), newTakeCommand(), newServeCommand())

    // FR18 of model-task-run-aggregate: 'boxes' reaches BoxesCommand#run, proven by its listing, and
    // reports the invocation as handled.
    def "dispatchNonRun() routes to BoxesCommand for the 'boxes' subcommand and returns true"() {
        when:
        def handled = dispatch.dispatchNonRun(new DefaultApplicationArguments('boxes'))

        then:
        handled
        boxesConsole.printed.join('').contains('gnomish-vol-t1-a1')
    }

    // FR13: 'status' actually reaches StatusCommand#run (PIT: VoidMethodCallMutator survivor) —
    // proven by its list-mode output, and reports the invocation as handled.
    def "dispatchNonRun() routes to StatusCommand for the 'status' subcommand and returns true"() {
        // A real (if empty) clone: since FR13 of harden-logging-observability a ref enumeration
        // git refuses fails the listing instead of rendering as a verified "no tasks", so the
        // dispatch target needs a directory git will actually enumerate.
        given: 'a clone with no task branches in it'
        assert gitExitCode(projectDir, 'init') == 0
        def args = new DefaultApplicationArguments('status', "--dir=${projectDir}".toString())
        def originalOut = System.out
        def captured = new ByteArrayOutputStream()
        System.out = new PrintStream(captured, true, 'UTF-8')

        when:
        def handled = dispatch.dispatchNonRun(args)

        then:
        handled
        captured.toString('UTF-8').contains('no tasks found')

        cleanup:
        System.out = originalOut
    }

    // FR22 of harden-verification-integrity: 'admit' reaches AdmitCommand#run — proven by its
    // own refusal of a task no branch exists for — and the configuration target needs its --dir.
    def "dispatchNonRun() routes to AdmitCommand for the 'admit' subcommand"() {
        given: 'a clone with no task branches in it'
        assert gitExitCode(projectDir, 'init') == 0
        def args = new DefaultApplicationArguments('admit', "--dir=${projectDir}".toString(), 'task-1')
        def originalOut = System.out
        def captured = new ByteArrayOutputStream()
        System.out = new PrintStream(captured, true, 'UTF-8')

        when:
        dispatch.dispatchNonRun(args)

        then:
        thrown(TaskNotFoundException)
        captured.toString('UTF-8').contains('task not found: task-1')

        cleanup:
        System.out = originalOut
    }

    def "the configuration target of an admit command line requires --dir"() {
        given:
        List<String> refusals = []

        when:
        ConfigurationTarget.of(new DefaultApplicationArguments('admit', 'task-1'), refusals)

        then:
        refusals == [
            '--dir is required (e.g. gnomish admit --dir=/path/to/clone <task>)'
        ]
    }

    // FR14: 'usage' actually reaches UsageCommand#run — proven by its distinct failure mode
    // (TaskNotFoundException, never thrown by StatusCommand's list mode) — and reports the
    // invocation as handled.
    def "dispatchNonRun() routes to UsageCommand for the 'usage' subcommand and returns true"() {
        // A real (if empty) clone: since task 9.13g of tighten-spec-contract the touchpoint fetch
        // requires the clone's ref backend before it writes, so an uninitialized directory is
        // refused as not a reftable clone — which would make this routing spec red for the wrong reason.
        given: 'a clone with no task branches in it'
        assert gitExitCode(projectDir, 'init') == 0
        def args = new DefaultApplicationArguments('usage', "--dir=${projectDir}".toString(), 'task-1')

        when:
        dispatch.dispatchNonRun(args)

        then: 'the exception itself proves UsageCommand#run — not StatusCommand#run, not a silent no-op — ran'
        thrown(TaskNotFoundException)
    }

    // FR14, PIT NO_COVERAGE: the previous scenario's usage command throws before ever reaching
    // dispatchNonRun's own `return true`, leaving that line unexercised — this scenario drives a
    // 'usage' invocation that finds a real task branch and completes normally, so execution
    // actually reaches and returns `true`.
    def "dispatchNonRun() returns true for a 'usage' subcommand that completes without error"() {
        given: 'a real git clone carrying one task branch, so UsageCommand#run finds it and returns normally'
        def cloneDir = initWorkingRepo(projectDir, 'clone')
        def runner = new GitProcessRunner()
        new File(cloneDir.toFile(), 'a.txt').text = 'first'
        commitAll(cloneDir)
        def clone = RegisteredCloneFixture.registered(homeDir, cloneDir)
        new GitTaskRepository(runner, clone, TaskGitFixture.real().epochs(), new VirtualClock())
                .createTask(new TaskContext('PROJ-1', UntrustedText.tracker('T'), UntrustedText.tracker('B'), []), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('build'))

        // FR3 of add-project-registry: usage reads the clone the loader resolved for --dir
        def usageDispatch = new SubcommandDispatch(
                new ReportCommands(statusCommand,
                new UsageCommand(TaskGitFixture.realClaimless(), RegisteredCloneFixture.scope(clone), LiveConsoleIO.onStdout(), new VirtualClock()),
                newBoardCommand(), newDashboardCommand()),
                dispatch.admitCommand(), dispatch.boxesCommand(), dispatch.takeCommand(), dispatch.serveCommand())
        def args = new DefaultApplicationArguments('usage', "--dir=${cloneDir}".toString(), 'PROJ-1')
        def originalOut = System.out
        System.out = new PrintStream(new ByteArrayOutputStream(), true, 'UTF-8')

        when:
        def handled = usageDispatch.dispatchNonRun(args)

        then:
        noExceptionThrown()
        handled

        cleanup:
        System.out = originalOut
    }

    // FR13, FR14: the 'run' subcommand (explicit or implicit) invokes neither command and reports
    // the invocation as NOT handled — the caller must still drive the run flow itself (PIT:
    // BooleanFalseReturnValsMutator survivor on this exact `return false`).
    def "dispatchNonRun() invokes neither command and returns false for the 'run' subcommand"() {
        given:
        def args = new DefaultApplicationArguments(sourceArgs as String[])
        def originalOut = System.out
        System.out = new PrintStream(new ByteArrayOutputStream(), true, 'UTF-8')

        when:
        def handled = dispatch.dispatchNonRun(args)

        then:
        noExceptionThrown()
        !handled

        cleanup:
        System.out = originalOut

        where:
        sourceArgs << [
            ['--dir=.', '--task=x'],
            ['run', '--dir=.', '--task=x']
        ]
    }

    // FR9 of add-tracker-port: 'take' reaches TakeCommand#run and reports the invocation as
    // handled — proven by TakeCommand's own distinct failure mode (a project with no .gnomish/
    // at all fails pipeline load, never StatusCommand's/UsageCommand's own error shapes).
    def "dispatchNonRun() routes to TakeCommand for the 'take' subcommand and returns true"() {
        given: 'a real git repo with a real origin (FR5, FR13 of add-base-ref-resolution), but no .gnomish/ tree at all'
        assert gitExitCode(projectDir, 'init') == 0
        Files.writeString(projectDir.resolve('README.md'), 'placeholder\n')
        commitAll(projectDir)
        addOrigin(projectDir, homeDir)
        def args = new DefaultApplicationArguments('take', "--dir=${projectDir}".toString())

        when:
        dispatch.dispatchNonRun(args)

        then: 'no .gnomish/ tree under projectDir: pipeline load fails, proving TakeCommand#run ran'
        thrown(IOException)
    }

    /** A minimal, valid `.gnomish/` tree with a `tracker: github` section, under {@code root}. */
    private static void writeMinimalPipeline(Path root) {
        Files.createDirectories(root.resolve('.gnomish/stages/build'))
        Files.writeString(root.resolve('.gnomish/pipeline.yaml'), 'stages:\n  - build\n')
        Files.writeString(root.resolve('.gnomish/stages/build/instructions.md'), 'build it\n')
        Files.writeString(root.resolve('.gnomish/stages/build/stage.yaml'),
                'purpose: build it\nexecutor:\n  type: agent-cli\n  model: model-x\n' +
                'instructions: stages/build/instructions.md\nadvancement: auto\n')
        Files.writeString(root.resolve('.gnomish/config.yaml'),
                'schemaVersion: "1"\nautonomy:\n  attemptLimit: 3\ntracker:\n  type: github\n' +
                '  github:\n    api-url: https://api.github.com\n    repo: acme/widgets\n')
    }

    // FR2 of add-factory-serve (task 5.1), PIT NO_COVERAGE: 'serve' reaches ServeCommand#run
    // (VoidMethodCallMutator survivor); a reachable tracker binding plus the non-blocking
    // FeedAutomatonStarter test seam (documented on ServeCommand#run) lets the invocation
    // complete normally, exercising dispatchNonRun's `return true` for SERVE (BooleanFalseReturnValsMutator survivor).
    def "dispatchNonRun() routes to ServeCommand for the 'serve' subcommand and returns true"() {
        given: 'a serve-only dispatch, wired with a reachable tracker factory and a starter that records invocation'
        assert gitExitCode(projectDir, 'init') == 0
        writeMinimalPipeline(projectDir)
        // FR5, FR13 of add-base-ref-resolution: a real serve startup resolves and refreshes its
        // base against a real 'origin' remote, never the clone's local HEAD.
        commitAll(projectDir)
        addOrigin(projectDir, homeDir)
        def starterInvoked = new AtomicBoolean(false)
        def trackerStub = Stub(Tracker)
        def serveDispatch = new SubcommandDispatch(
                dispatch.reportCommands(), dispatch.admitCommand(), dispatch.boxesCommand(), dispatch.takeCommand(),
                ServeCommands.of(
                        newAssembly(new ByteArrayInputStream(new byte[0]), System.out, testProperties(), time), TaskGitFixture.real(),
                        registeredClone(), 'taskId',
                        testProperties(), new ServeProperties(0, null, null, null, null, null, null, null, null, null), new TrackerWiring([github: new FixedTrackerAdapterFactory({
                                trackerStub
                            })], MapSecretsProvider.NONE, TrackerValidatorStub.acceptingGithubSource(), VirtualTimeEquipment.create()), { FeedAutomaton automaton ->
                            starterInvoked.set(true)
                        } as FeedAutomatonStarter, SandboxLifecyclePass.NONE, ContainerTakeSupportFixture.hostOnly(),
                        LiveConsoleIO.onStderr()))
        def args = new DefaultApplicationArguments('serve', "--dir=${projectDir}".toString())

        when:
        def handled = serveDispatch.dispatchNonRun(args)

        then: 'ServeCommand.run() genuinely executed through to starting the feed automaton'
        noExceptionThrown()
        starterInvoked.get()
        handled
    }

    // FR1 of add-board-command (design D1), task 3.1/3.2: 'board' reaches BoardCommand#run —
    // proven by its own distinct failure mode (projectDir has no .gnomish/, so pipeline load
    // fails with an IOException, distinct from every other subcommand's failure shape here); the
    // real board behavior itself is BoardCommandSpec's job, not this routing spec's.
    def "dispatchNonRun() routes to BoardCommand for the 'board' subcommand"() {
        given:
        def args = new DefaultApplicationArguments('board', "--dir=${projectDir}".toString())

        when:
        dispatch.dispatchNonRun(args)

        then:
        thrown(IOException)
    }

    // FR1 of add-board-command (design D1), PIT NO_COVERAGE + BooleanFalseReturnVals: the routing
    // scenario above throws before ever reaching dispatchNonRun's own `return true` for BOARD. This
    // scenario drives a 'board' invocation that finds a real .gnomish/ tree and a reachable
    // read-only tracker, so BoardCommand#run completes normally and execution actually reaches and
    // returns `true`.
    def "dispatchNonRun() returns true for a 'board' subcommand that completes without error"() {
        given: 'a board-only dispatch with a valid pipeline and a tracker returning empty listings'
        writeMinimalPipeline(projectDir)
        def boardTrackerStub = Stub(Tracker)
        def boardDispatch = new SubcommandDispatch(
                new ReportCommands(statusCommand, usageCommand,
                new BoardCommand(time.clock(), testProperties(), RegisteredCloneFixture.scope(registeredClone()),
                new TrackerWiring([github: new FixedTrackerAdapterFactory({
                        boardTrackerStub
                    })], MapSecretsProvider.NONE, TrackerValidatorStub.acceptingGithubSource(), VirtualTimeEquipment.create()),
                LiveConsoleIO.onStdout()),
                newDashboardCommand()),
                dispatch.admitCommand(), dispatch.boxesCommand(), dispatch.takeCommand(), dispatch.serveCommand())
        def args = new DefaultApplicationArguments('board', "--dir=${projectDir}".toString())
        def originalOut = System.out
        System.out = new PrintStream(new ByteArrayOutputStream(), true, 'UTF-8')

        when:
        def handled = boardDispatch.dispatchNonRun(args)

        then:
        noExceptionThrown()
        handled

        cleanup:
        System.out = originalOut
    }

    // FR1 of add-dashboard-page (design D8): 'dashboard' reaches DashboardCommand#run — proven by
    // its own distinct failure mode (projectDir has no .gnomish/, so pipeline load fails with
    // an IOException, the same shape 'board' fails with but via a genuinely distinct call path).
    def "dispatchNonRun() routes to DashboardCommand for the 'dashboard' subcommand"() {
        given:
        def args = new DefaultApplicationArguments('dashboard', "--dir=${projectDir}".toString())

        when:
        dispatch.dispatchNonRun(args)

        then:
        thrown(IOException)
    }

    // FR1 of add-dashboard-page, PIT NO_COVERAGE + BooleanFalseReturnVals: the routing scenario
    // above throws before ever reaching dispatchNonRun's own `return true` for DASHBOARD. This
    // scenario drives a 'dashboard' invocation that finds a real .gnomish/ tree and a reachable
    // read-only tracker, so DashboardCommand#run completes normally (a one-shot render) and
    // execution actually reaches and returns `true`.
    def "dispatchNonRun() returns true for a 'dashboard' subcommand that completes without error"() {
        given: 'a dashboard-only dispatch with a valid pipeline and a tracker returning empty listings'
        writeMinimalPipeline(projectDir)
        def dashboardTrackerStub = Stub(Tracker)
        def dashboardDispatch = new SubcommandDispatch(
                new ReportCommands(statusCommand, usageCommand, newBoardCommand(),
                new DashboardCommand(time, RegisteredCloneFixture.scope(registeredClone()),
                testProperties(),
                new TrackerWiring([github: new FixedTrackerAdapterFactory({
                        dashboardTrackerStub
                    })], MapSecretsProvider.NONE, TrackerValidatorStub.acceptingGithubSource(), VirtualTimeEquipment.create()))),
                dispatch.admitCommand(), dispatch.boxesCommand(), dispatch.takeCommand(), dispatch.serveCommand())
        def args = new DefaultApplicationArguments('dashboard', "--dir=${projectDir}".toString())

        when:
        def handled = dashboardDispatch.dispatchNonRun(args)

        then:
        noExceptionThrown()
        handled
    }
}
