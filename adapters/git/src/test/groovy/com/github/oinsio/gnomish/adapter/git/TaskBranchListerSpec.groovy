package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.git.TaskWorktreePath
import com.github.oinsio.gnomish.app.port.git.TaskListRow
import com.github.oinsio.gnomish.app.port.git.TaskListingFailedException
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolCall
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.testfixtures.standin.StandIn
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR13 of add-git-workflow (task 5.4): enumerates local + remote-tracking {@code gnomish/*}
 * branches, deduplicated per task with the local tip preferred, into a compact
 * {@link TaskListRow} summary — the source for {@code gnomish status}'s list mode. FR13 of
 * fix-torn-pair-read: a branch whose pair git refused to read is a row of its own.
 */
class TaskBranchListerSpec extends Specification implements PlumbingCommitFixture, RegisteredBranchFixture {

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    def lister = new TaskBranchLister(runner)
    Path cloneDir
    RegisteredClone registeredClone

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'clone')
        commit(cloneDir, 'a.txt', 'first')
        registeredClone = RegisteredCloneFixture.registered(tempDir.resolve('home'), cloneDir)
    }

    /** The worktree a task's own branch is checked out into, in the clone's worktree folder. */
    private static Path worktreeFor(RegisteredClone clone, String taskId) {
        TaskWorktreePath.resolve(clone, taskId)
    }

    /** Registers {@code repo} as a clone through the production registry. */
    private RegisteredClone register(Path repo) {
        RegisteredCloneFixture.registered(tempDir.resolve('home'), repo)
    }

    /** Creates {@code taskId} at {@code implement} stage start off the clone's current HEAD. */
    private void createTaskAtHead(RegisteredClone clone, String taskId) {
        Path repo = clone.clonePath()
        new GitTaskRepository(runner, clone, ClaimEpochSource.NONE, new VirtualClock()).createTask(
                new TaskContext(taskId, UntrustedText.tracker('T'), UntrustedText.tracker('B'), []),
                TaskStart.commit(repo, 'HEAD'),
                TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD),
                StartStates.at('implement'))
        registerTip(repo, taskId)
    }

    private void createLocalTask(String taskId, String stage = 'implement', int attemptsUsed = 0) {
        createTaskAtHead(registeredClone, taskId)
        def worktree = worktreeFor(registeredClone, taskId)
        def state = new TaskState(new Position.AtStage(stage), StageVisit.first(), attemptsUsed, [], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
        def trace = new ToolTrace(new AttemptKey(taskId, stage, 0), [
            new ToolCall(0, 'bash', Instant.parse('2026-07-18T09:00:00Z'), Duration.ofMillis(100))
        ])
        HostRoundPersistence.over(runner, worktree, taskId, ClaimEpochSource.NONE)
                .persist(taskId, RoundStates.withRound(state, trace.key()), trace)
        registerTip(registeredClone.clonePath(), taskId)
    }

    /** Records one completed round on an existing task branch, so its tip classifies as in-flight. */
    private void recordRound(String taskId, String stage = 'implement') {
        def worktree = worktreeFor(registeredClone, taskId)
        def state = StartStates.at(stage).recordQualityFailure(AttemptRecords.of(
                        0, AttemptRecord.Result.QUALITY_FAILURE, Instant.EPOCH, [],
                        ExecutorUsage.none(), [], Stop.none()), ExecutorVersions.none())
        HostRoundPersistence.over(runner, worktree, taskId, ClaimEpochSource.NONE).persist(taskId, state,
                new ToolTrace(new AttemptKey(taskId, stage, 0), []))
        registerTip(registeredClone.clonePath(), taskId)
    }

    // Scenario: cli/task-inspection / Overview of all tasks
    def "FR13: overview of all tasks — three local gnomish branches are all listed with stage and attempts"() {
        given:
        createLocalTask('PROJ-1', 'implement', 0)
        createLocalTask('PROJ-2', 'verify', 1)
        createLocalTask('PROJ-3', 'implement', 2)

        when:
        def rows = lister.list(cloneDir)

        then:
        rows.size() == 3
        rows*.taskId() as Set == ['PROJ-1', 'PROJ-2', 'PROJ-3'] as Set
        rows.find { it.taskId() == 'PROJ-2' }.stage() == 'verify'
        rows.find { it.taskId() == 'PROJ-2' }.attemptsUsed() == 1
        rows.every { it.outcome() == null }
    }

    // FR1 of make-checkpoint-gate-durable: a task held at a gate lists under the stage that passed
    def "FR13: a task held at a gate is listed with the stage that passed"() {
        given:
        createTaskAtHead(registeredClone, 'PROJ-1')
        def state = new TaskState(new Position.AwaitingApproval('release'), StageVisit.first(), 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
        HostRoundPersistence.over(runner, worktreeFor(registeredClone, 'PROJ-1'), 'PROJ-1', ClaimEpochSource.NONE)
                .persist('PROJ-1', RoundStates.withRound(state, new AttemptKey('PROJ-1', 'release', 0)),
                new ToolTrace(new AttemptKey('PROJ-1', 'release', 0), []))

        when:
        def rows = lister.list(cloneDir)

        then:
        rows*.stage() == ['release']
    }

    // Scenario: cli/task-inspection / Remote-only tasks are listed once
    def "FR13: remote-only tasks are listed once, and a task present both locally and on origin reads from its local tip"() {
        // Each createTask below resolves its start commit in the very repository the branch is cut
        //     in. Resolving it in `cloneDir` instead only ever worked by SHA coincidence: that repo
        //     and `seed-clone` commit the same tree, message and author, so their commits share a
        //     SHA whenever both land inside one second — and diverge, with "base commit is not in
        //     this clone", as soon as the suite is under enough load to straddle a second boundary.
        given: 'a bare origin, a seed clone that pushes two task branches, and an observer clone with only one local'
        def bare = initBareRepo(tempDir, 'origin.git')
        def seedRepo = initWorkingRepo(tempDir, 'seed-clone')
        commit(seedRepo, 'a.txt', 'first')
        addRemote(seedRepo, 'origin', bare.toString())
        runner.run(seedRepo, 'push', 'origin', 'HEAD:refs/heads/main')

        def seed = register(seedRepo)
        // Task REMOTE-ONLY: created and pushed from the seed clone, never checked out locally by the observer.
        createTaskAtHead(seed, 'REMOTE-ONLY')
        HostRoundPersistence.over(runner, worktreeFor(seed, 'REMOTE-ONLY'), 'REMOTE-ONLY', ClaimEpochSource.NONE)
                .persist('REMOTE-ONLY', RoundStates.recorded(new ToolTrace(new AttemptKey('REMOTE-ONLY', 'implement', 0), [
                    new ToolCall(0, 'bash', Instant.parse('2026-07-18T09:00:00Z'), Duration.ofMillis(50))
                ]).key()),
                new ToolTrace(new AttemptKey('REMOTE-ONLY', 'implement', 0), [
                    new ToolCall(0, 'bash', Instant.parse('2026-07-18T09:00:00Z'), Duration.ofMillis(50))
                ]))
        registerTip(worktreeFor(seed, 'REMOTE-ONLY'), 'REMOTE-ONLY')
        runner.run(worktreeFor(seed, 'REMOTE-ONLY'), 'push', 'origin', 'gnomish/REMOTE-ONLY', 'refs/gnomish-factory/REMOTE-ONLY')

        // Task BOTH: pushed from the seed clone too, so origin carries it.
        createTaskAtHead(seed, 'BOTH')
        HostRoundPersistence.over(runner, worktreeFor(seed, 'BOTH'), 'BOTH', ClaimEpochSource.NONE)
                .persist('BOTH', RoundStates.recorded(new ToolTrace(new AttemptKey('BOTH', 'implement', 0), [
                    new ToolCall(0, 'bash', Instant.parse('2026-07-18T09:00:00Z'), Duration.ofMillis(50))
                ]).key()),
                new ToolTrace(new AttemptKey('BOTH', 'implement', 0), [
                    new ToolCall(0, 'bash', Instant.parse('2026-07-18T09:00:00Z'), Duration.ofMillis(50))
                ]))
        registerTip(worktreeFor(seed, 'BOTH'), 'BOTH')
        runner.run(worktreeFor(seed, 'BOTH'), 'push', 'origin', 'gnomish/BOTH', 'refs/gnomish-factory/BOTH')

        def observerClone = tempDir.resolve('observer-clone')
        seedClone(tempDir, bare.toString(), observerClone, '--branch', 'main', '--single-branch')
        // Fetch REMOTE-ONLY and BOTH as remote-tracking refs (no local branch), matching a peer instance's clone state.
        // Each with its factory register, as the touchpoint fetch lands it (design D13 of tighten-spec-contract).
        fetchFromOrigin(observerClone, 'refs/heads/gnomish/REMOTE-ONLY:refs/remotes/origin/gnomish/REMOTE-ONLY')
        fetchFromOrigin(observerClone, 'refs/gnomish-factory/REMOTE-ONLY:refs/gnomish-factory/REMOTE-ONLY')
        fetchFromOrigin(observerClone, 'refs/heads/gnomish/BOTH:refs/remotes/origin/gnomish/BOTH')

        def observer = register(observerClone)
        // BOTH also gets a local branch in the observer clone, at a further-along stage than origin.
        createTaskAtHead(observer, 'BOTH')
        def state = new TaskState(new Position.AtStage('verify'), StageVisit.first(), 0, [], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
        HostRoundPersistence.over(runner, worktreeFor(observer, 'BOTH'), 'BOTH', ClaimEpochSource.NONE)
                .persist('BOTH', RoundStates.withRound(state, new AttemptKey('BOTH', 'verify', 0)),
                new ToolTrace(new AttemptKey('BOTH', 'verify', 0), [
                    new ToolCall(0, 'bash', Instant.parse('2026-07-18T09:05:00Z'), Duration.ofMillis(50))
                ]))

        def observerLister = new TaskBranchLister(runner)

        when:
        def rows = observerLister.list(observerClone)

        then: 'each task is listed exactly once'
        rows.size() == 2
        rows*.taskId() as Set == ['REMOTE-ONLY', 'BOTH'] as Set

        and: 'BOTH is read from its local tip (stage verify), not the remote-tracking tip (stage implement)'
        rows.find { it.taskId() == 'BOTH' }.stage() == 'verify'

        and: 'REMOTE-ONLY is read from the remote-tracking ref, the only place it exists'
        rows.find { it.taskId() == 'REMOTE-ONLY' }.stage() == 'implement'
    }

    // FR13 of harden-logging-observability: an enumeration git refused established nothing about
    // which branches exist, so it must not render as "no tasks" — the empty table is a positive
    // claim, and printing it for a listing that never ran is the most misleading answer this
    // read-only command can give.
    // Scenario: cli/task-inspection / A failed enumeration is an error, not an empty table
    def "FR13: a refused enumeration is a command failure, not an empty table"() {
        given: 'a directory that is not a git repository at all, so for-each-ref exits non-zero'
        def notARepo = Files.createDirectory(tempDir.resolve('not-a-repo'))

        when:
        lister.list(notARepo)

        then: 'the command fails, naming the git failure'
        def failure = thrown(TaskListingFailedException)
        failure.message.contains('could not enumerate')
        failure.message.contains('gnomish/*')
    }


    // FR13, M6: the refusal's own evidence — git's exit code and its stderr — is recorded at DEBUG
    // beside the thrown failure, so raising verbosity explains the refusal while the operator-facing
    // report stays the single command failure (one fault reported once).
    def "FR13: a refused enumeration records git's exit code and stderr at DEBUG"() {
        given: 'a directory that is not a git repository at all, so for-each-ref exits non-zero'
        def notARepo = Files.createDirectory(tempDir.resolve('not-a-repo-debug'))

        when:
        def events = LogCaptureSupport.capture(TaskBranchLister, Level.DEBUG) {
            try {
                lister.list(notARepo)
            } catch (TaskListingFailedException expected) {
                assert expected != null
            }
            null
        }

        then: 'exactly one line — the local enumeration refused before the remote one was attempted'
        events.size() == 1

        and: 'it names the refused ref pattern and git\'s exit, at DEBUG and with no stack trace'
        events[0].level == Level.DEBUG
        events[0].formattedMessage.startsWith('ref enumeration of refs/heads/gnomish/* exited ')
        events[0].throwableProxy == null
    }

    def "FR13: no gnomish/* branches anywhere returns an empty list without crashing"() {
        when:
        def rows = lister.list(cloneDir)

        then:
        noExceptionThrown()
        rows.isEmpty()
    }

    // PIT BooleanTrueReturnValsMutator on listRefs' filter lambda: a real `for-each-ref
    // refs/heads/gnomish/*` never emits a blank line or a ref outside the prefix, so this is
    // proven against a thin fake-git wrapper script (this codebase has no Mockito and
    // GitProcessRunner is final, so GitProcessRunner's own gitBinary constructor seam — the same
    // one GitProcessRunnerSpec's "nonexistent binary" scenario relies on — substitutes the
    // committed `for-each-ref-noisy` stand-in, which answers `for-each-ref` with a blank line and
    // an out-of-prefix ref ahead of the real one and delegates every other subcommand to the real
    // git binary unchanged).
    def "FR13: blank lines and out-of-prefix refs from for-each-ref are filtered out"() {
        given:
        createLocalTask('PROJ-1')
        def fakeGit = StandIn.git('for-each-ref-noisy')
        def fakeRunner = new GitProcessRunner(fakeGit.toString())
        def fakeLister = new TaskBranchLister(fakeRunner)

        when:
        def rows = fakeLister.list(cloneDir)

        then: 'only the real gnomish ref was read back — the blank line and unrelated ref never reached readRow'
        rows.size() == 1
        rows[0].taskId() == 'PROJ-1'
    }

    // Scenario: cli/task-inspection / Mixed-shape repository lists one row per task
    def "FR16: a mixed-shape clone lists one row per branch, each carrying its shape"() {
        given: 'a delivered branch, a freshly created one, an in-flight one and a parked one'
        def repository = new GitTaskRepository(runner, registeredClone, ClaimEpochSource.NONE, new VirtualClock())
        createLocalTask('DELIVERED-1')
        repository.apply('DELIVERED-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY)), TrackerWrite.OWED))
        repository.finishCleanup('DELIVERED-1')
        registerTip(cloneDir, 'DELIVERED-1')
        createTaskAtHead(registeredClone, 'FRESH-1')
        createLocalTask('FLIGHT-1')
        recordRound('FLIGHT-1')
        createLocalTask('PARKED-1')
        repository.apply('PARKED-1', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Paused(StartStates.at('verify'), FinalContextFixture.ANY, 'implement')), TrackerWrite.OWED))
        registerTip(cloneDir, 'PARKED-1')

        when:
        def rows = lister.list(cloneDir)

        then: 'exactly four rows, each rendering its own shape without an error'
        noExceptionThrown()
        rows.size() == 4
        def byId = rows.collectEntries { [(it.taskId()): it] }
        byId['DELIVERED-1'].shape() instanceof BranchShape.Delivered
        byId['FRESH-1'].shape() == new BranchShape.Run(new RunState.Created())
        byId['FLIGHT-1'].shape() == new BranchShape.Run(new RunState.InProgress())
        byId['PARKED-1'].shape() == new BranchShape.Run(new RunState.Parked())

        and: 'the in-flight row still carries its content facts'
        byId['FLIGHT-1'].attemptsUsed() == 1
        byId['PARKED-1'].outcome() == 'paused'
    }

    // Scenario: cli/task-inspection / One bad branch never kills the listing
    def "FR16, UX4: one unparseable branch degrades to its own diagnostic row and never kills the listing"() {
        given: 'two healthy tasks and one whose state.json was corrupted at the tip'
        createLocalTask('HEALTHY-1')
        recordRound('HEALTHY-1')
        createLocalTask('HEALTHY-2')
        recordRound('HEALTHY-2')
        createLocalTask('BROKEN-1')
        def worktree = worktreeFor(registeredClone, 'BROKEN-1')
        new File(worktree.toFile(), '.gnomish-task/state.json').text = '{ not json at all'
        commitAll(worktree, 'break state')
        registerTip(cloneDir, 'BROKEN-1')

        when:
        def rows = lister.list(cloneDir)

        then: 'the healthy tasks render normally'
        noExceptionThrown()
        rows.size() == 3
        rows.find {
            it.taskId() == 'HEALTHY-1'
        }.shape() == new BranchShape.Run(new RunState.InProgress())
        rows.find {
            it.taskId() == 'HEALTHY-2'
        }.shape() == new BranchShape.Run(new RunState.InProgress())

        and: 'the bad branch is one row naming its shape, identified by its branch name'
        def broken = rows.find { it.shape() instanceof BranchShape.Corrupt }
        broken.taskId() == 'BROKEN-1'
        (broken.shape() as BranchShape.Corrupt).reason().startsWith('state.json')
        broken.stage() == null
    }

    // Scenario: cli/task-inspection / A branch whose register git refused to read is one row
    def "FR13: a branch whose register names an object the clone does not hold is one row beside the healthy ones"() {
        given: 'the damaged branch lists between two healthy ones'
        createLocalTask('A-HEALTHY')
        createLocalTask('B-DAMAGED')
        createLocalTask('C-HEALTHY')
        loseCommitOf(cloneDir, FactoryRegisterRefs.of('B-DAMAGED').name())

        when:
        def rows = lister.list(cloneDir)

        then: 'three rows, in the order the branches list'
        rows.size() == 3
        rows[0].taskId() == 'A-HEALTHY'
        rows[2].taskId() == 'C-HEALTHY'
        [rows[0], rows[2]].every {
            it.shape() instanceof BranchShape.Run && it.stage() == 'implement'
        }

        and: "the damaged one names its branch and carries git's refusal"
        rows[1].branchName() == 'B-DAMAGED'
        rows[1].refusal().message.contains('bad ref refs/gnomish-factory/B-DAMAGED')
        rows[1].refusal().cutOff().isEmpty()
    }

    // FR3, FR16: a pre-contract tip carries identity without state, so there is nothing to read a
    // stage or an authoritative taskId from — the row is the shape, labelled by the branch name.
    def "FR16: a pre-contract branch (task.json without state.json) is one row carrying its shape"() {
        given:
        createTaskAtHead(registeredClone, 'PRE-1')
        def worktree = worktreeFor(registeredClone, 'PRE-1')
        runner.run(worktree, 'rm', '-f', '.gnomish-task/state.json')
        commitAll(worktree, 'drop state')
        registerTip(cloneDir, 'PRE-1')

        when:
        def rows = lister.list(cloneDir)

        then:
        noExceptionThrown()
        rows.size() == 1
        rows[0].shape() == new BranchShape.Run(new RunState.Created())
        rows[0].taskId() == 'PRE-1'
        rows[0].stage() == null
        rows[0].attemptsUsed() == 0
        rows[0].outcome() == null
    }
}
