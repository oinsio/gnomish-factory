package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.git.BranchStateResult
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolCall
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR13, NFR-O1 of add-git-workflow: reads {@code .gnomish-task/} files straight from the task
 * branch tip via {@code git show} — no worktree, no checkout, no local branch — and hands over
 * the task's record and state, both read from the one tip. The base the task is pinned to comes with
 * the record (design D21 of add-signal-transitions).
 */
class BranchStateReaderSpec extends Specification implements BareGitRepoFixture, RegisteredBranchFixture {

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    def reader = new BranchStateReader(runner, VirtualTimeGitRetries.gitInfrastructure())
    Path cloneDir
    RegisteredClone registeredClone

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'clone')
        new File(cloneDir.toFile(), 'a.txt').text = 'first'
        runner.run(cloneDir, 'add', 'a.txt')
        runner.run(cloneDir, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit', '-m', 'init')
        registeredClone = RegisteredCloneFixture.registered(tempDir.resolve('home'), cloneDir)
    }

    private GitTaskRepository taskRepository() {
        new GitTaskRepository(runner, registeredClone, ClaimEpochSource.NONE, new VirtualClock())
    }

    private Path worktreeFor(String taskId) {
        registeredClone.worktrees().resolve(taskId)
    }

    private void persistRound(String taskId, TaskState state, String stage = 'implement', int round = 0) {
        def persistence = HostRoundPersistence.over(runner, worktreeFor(taskId), taskId, ClaimEpochSource.NONE)
        def trace = new ToolTrace(new AttemptKey(taskId, stage, round), [
            new ToolCall(0, 'bash', Instant.parse('2026-07-18T09:00:00Z'), Duration.ofMillis(100))
        ])
        persistence.persist(taskId, RoundStates.withRound(state, trace.key()), trace)
    }

    def "FR13: a task with only task.json (no rounds yet) reads back as a record with no outcome"() {
        given:
        def context = new TaskContext('PROJ-1', UntrustedText.tracker('Fix the thing'), UntrustedText.tracker('Body text'), [])
        taskRepository().createTask(context, TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        persistRound('PROJ-1', StartStates.at('implement'))

        when:
        registerTip(cloneDir, 'PROJ-1')
        def result = reader.read(cloneDir, 'PROJ-1')

        then:
        result instanceof BranchStateResult.Found
        def found = result as BranchStateResult.Found
        found.record().context().taskId() == 'PROJ-1'
        found.record().context().title().forLog() == 'Fix the thing'
        found.state().position() == new Position.AtStage('implement')

        and: 'the pinned base comes from the same read, for the command that reads the law (FR16 of add-signal-transitions)'
        found.record().pin() == TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD)
        found.record().baseCommit() == gitOutput(cloneDir, 'rev-parse', 'HEAD')

        and: 'outcome is null — the visit is still in progress'
        found.record().outcome() == null
    }

    def "FR13: interrupted task (rounds present, task.json outcome null) reads back in progress, with no outcome"() {
        given: 'a task that recorded a round but crashed before any recordOutcome call'
        taskRepository().createTask(new TaskContext('PROJ-2', UntrustedText.tracker('T'), UntrustedText.tracker('B'), []), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        persistRound('PROJ-2', StartStates.at('implement'))

        when:
        registerTip(cloneDir, 'PROJ-2')
        def result = reader.read(cloneDir, 'PROJ-2')

        then:
        def found = result as BranchStateResult.Found
        found.record().outcome() == null
        found.state().position() == new Position.AtStage('implement')
    }

    def "FR5: a task with a recorded terminal outcome surfaces it, unlike the interrupted case"() {
        given:
        taskRepository().createTask(new TaskContext('PROJ-3', UntrustedText.tracker('T'), UntrustedText.tracker('B'), []), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        persistRound('PROJ-3', StartStates.at('implement'))
        taskRepository().apply('PROJ-3', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Paused(StartStates.at('verify'), FinalContextFixture.ANY, 'implement')), TrackerWrite.OWED))

        when:
        registerTip(cloneDir, 'PROJ-3')
        def result = reader.read(cloneDir, 'PROJ-3')

        then:
        def found = result as BranchStateResult.Found
        found.record().outcome() instanceof RecordedOutcome.Paused
        (found.record().outcome() as RecordedOutcome.Paused).passedStage() == 'implement'
    }

    def "FR5: an escalated task surfaces both outcome and lastEscalation from durable state"() {
        given:
        taskRepository().createTask(new TaskContext('PROJ-4', UntrustedText.tracker('T'), UntrustedText.tracker('B'), []), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        persistRound('PROJ-4', StartStates.at('implement'))
        def escalation = new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), ConsultOptions.ofGnome([
            UntrustedText.agent('yes'),
            UntrustedText.agent('no')
        ]))
        taskRepository().apply('PROJ-4', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(StartStates.at('implement'), FinalContextFixture.ANY, escalation)), TrackerWrite.OWED))

        when:
        registerTip(cloneDir, 'PROJ-4')
        def result = reader.read(cloneDir, 'PROJ-4')

        then:
        def found = result as BranchStateResult.Found
        found.record().outcome() instanceof RecordedOutcome.Escalated
        found.record().lastEscalation() == escalation
    }

    def "FR13: decisions recorded on the branch round-trip into the record"() {
        given:
        taskRepository().createTask(new TaskContext('PROJ-5', UntrustedText.tracker('T'), UntrustedText.tracker('B'), []), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        persistRound('PROJ-5', StartStates.at('implement'))
        taskRepository().apply('PROJ-5', new RunCommand.ArbiterDecided(new Decision('proceed', 'implement', 'operator', null, DecisionScope.TASK), RuleFreeLaw.DEFINITION))

        when:
        registerTip(cloneDir, 'PROJ-5')
        def result = reader.read(cloneDir, 'PROJ-5')

        then:
        def found = result as BranchStateResult.Found
        found.record().context().decisions()*.body() == ['proceed']
    }

    // FR13 of tighten-spec-contract (D13, amended 2026-10-13): a full `git clone` brings the branch
    //     as a tracking ref without its register; the touchpoint fetch still lands the register.
    // Scenario: cli/task-inspection / Status of a branch the clone holds only as a tracking ref
    def "FR13: a task branch reachable only via origin is read the same way, no local branch created (#observer)"() {
        given: 'a bare origin carrying the task branch, and a fresh clone without a local branch for it'
        def bare = initBareRepo(tempDir, 'origin.git')
        def seedRepo = initWorkingRepo(tempDir, 'seed-clone')
        new File(seedRepo.toFile(), 'a.txt').text = 'first'
        runner.run(seedRepo, 'add', 'a.txt')
        runner.run(seedRepo, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit', '-m', 'init')
        FixtureGitConfig.addRemote(seedRepo, 'origin', bare.toString())
        runner.run(seedRepo, 'push', 'origin', 'HEAD:refs/heads/main')

        def seedRegistered = RegisteredCloneFixture.registered(tempDir.resolve('seed-worktrees'), seedRepo)
        new GitTaskRepository(runner, seedRegistered, ClaimEpochSource.NONE, new VirtualClock()).createTask(
                new TaskContext('PROJ-6', UntrustedText.tracker('T'), UntrustedText.tracker('B'), []), TaskStart.commit(seedRepo, 'HEAD'),
                TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        HostRoundPersistence.over(runner, seedRegistered.worktrees().resolve('PROJ-6'), 'PROJ-6', ClaimEpochSource.NONE)
                .persist('PROJ-6', RoundStates.recorded(new ToolTrace(new AttemptKey('PROJ-6', 'implement', 0), [
                    new ToolCall(0, 'bash', Instant.parse('2026-07-18T09:00:00Z'), Duration.ofMillis(50))
                ]).key()),
                new ToolTrace(new AttemptKey('PROJ-6', 'implement', 0), [
                    new ToolCall(0, 'bash', Instant.parse('2026-07-18T09:00:00Z'), Duration.ofMillis(50))
                ]))
        registerTip(seedRegistered.worktrees().resolve('PROJ-6'), 'PROJ-6')
        runner.run(seedRegistered.worktrees().resolve('PROJ-6'), 'push', 'origin', 'gnomish/PROJ-6', 'refs/gnomish-factory/PROJ-6')

        def observerClone = tempDir.resolve('observer-clone')
        seedClone(tempDir, bare.toString(), observerClone, *cloneArgs)
        assert (runner.run(observerClone, 'rev-parse', '--verify', '--quiet', 'refs/remotes/origin/gnomish/PROJ-6').exitCode() == 0) == tracked
        assert runner.run(observerClone, 'rev-parse', '--verify', '--quiet', 'refs/gnomish-factory/PROJ-6').exitCode() != 0

        when:
        def result = reader.read(observerClone, 'PROJ-6')

        then:
        result instanceof BranchStateResult.Found
        (result as BranchStateResult.Found).record().context().taskId() == 'PROJ-6'

        and: 'no local branch was created — only the remote-tracking ref from the narrow fetch'
        runner.run(observerClone, 'rev-parse', '--verify', '--quiet', 'refs/heads/gnomish/PROJ-6').exitCode() != 0
        runner.run(observerClone, 'rev-parse', '--verify', '--quiet', 'refs/remotes/origin/gnomish/PROJ-6').exitCode() == 0

        and: 'the working copy is untouched — still on main, clean status'
        runner.run(observerClone, 'branch', '--show-current').stdout().forParsing().trim() == 'main'
        runner.run(observerClone, 'status', '--porcelain').stdout().forParsing().trim() == ''

        where:
        observer | cloneArgs | tracked
        'single-branch clone, no tracking ref' | [
            '--branch',
            'main',
            '--single-branch'
        ] | false
        'full clone, tracking ref and no register' | ['--branch', 'main'] | true
    }

    def "FR13: branch absent everywhere is reported as not-found, not an exception"() {
        when:
        def result = reader.read(cloneDir, 'NO-SUCH-TASK')

        then:
        noExceptionThrown()
        result instanceof BranchStateResult.NotFound
    }

    def "FR16: unknown state.json version classifies as UnsupportedVersion naming the file and both versions, no exception"() {
        given:
        taskRepository().createTask(new TaskContext('PROJ-7', UntrustedText.tracker('T'), UntrustedText.tracker('B'), []), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        persistRound('PROJ-7', StartStates.at('implement'))
        def worktree = worktreeFor('PROJ-7')
        def stateFile = new File(worktree.toFile(), '.gnomish-task/state.json')
        stateFile.text = stateFile.text.replaceFirst(/"version"\s*:\s*2/, '"version":1')
        runner.run(worktree, 'add', '-A')
        runner.run(worktree, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit', '-m', 'corrupt version')

        when:
        registerTip(cloneDir, 'PROJ-7')
        def result = reader.read(cloneDir, 'PROJ-7')

        then: 'the shape is the answer, not a thrown version gate (NFR-R2)'
        noExceptionThrown()
        def shape = (result as BranchStateResult.Shaped).shape() as BranchShape.UnsupportedVersion
        shape.fileName() == 'state.json'
        shape.observedVersion() == 1
        shape.supportedVersion() == 2
    }

    def "FR16: unknown task.json version classifies as UnsupportedVersion naming task.json"() {
        given:
        taskRepository().createTask(new TaskContext('PROJ-8', UntrustedText.tracker('T'), UntrustedText.tracker('B'), []), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        persistRound('PROJ-8', StartStates.at('implement'))
        def worktree = worktreeFor('PROJ-8')
        def taskFile = new File(worktree.toFile(), '.gnomish-task/task.json')
        taskFile.text = taskFile.text.replaceFirst(/"version"\s*:\s*2/, '"version":7')
        runner.run(worktree, 'add', '-A')
        runner.run(worktree, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit', '-m', 'corrupt version')

        when:
        registerTip(cloneDir, 'PROJ-8')
        def result = reader.read(cloneDir, 'PROJ-8')

        then:
        noExceptionThrown()
        def shape = (result as BranchStateResult.Shaped).shape() as BranchShape.UnsupportedVersion
        shape.fileName() == 'task.json'
        shape.observedVersion() == 7
    }

    def "FR16: an unparseable state.json classifies as Corrupt instead of failing the read"() {
        given:
        taskRepository().createTask(new TaskContext('PROJ-10', UntrustedText.tracker('T'), UntrustedText.tracker('B'), []), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        persistRound('PROJ-10', StartStates.at('implement'))
        def worktree = worktreeFor('PROJ-10')
        new File(worktree.toFile(), '.gnomish-task/state.json').text = '{ this is not json'
        runner.run(worktree, 'add', '-A')
        runner.run(worktree, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit', '-m', 'break state')

        when:
        registerTip(cloneDir, 'PROJ-10')
        def result = reader.read(cloneDir, 'PROJ-10')

        then:
        noExceptionThrown()
        def shape = (result as BranchStateResult.Shaped).shape()
        shape instanceof BranchShape.Corrupt
        (shape as BranchShape.Corrupt).reason().startsWith('state.json')
    }

    def "FR16: a delivered branch (cleanup stripped .gnomish-task/) classifies as Delivered, not a missing-file failure"() {
        given:
        taskRepository().createTask(new TaskContext('PROJ-11', UntrustedText.tracker('T'), UntrustedText.tracker('B'), []), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        persistRound('PROJ-11', StartStates.at('implement'))
        def repository = taskRepository()
        repository.apply('PROJ-11', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY)), TrackerWrite.OWED))
        repository.finishCleanup('PROJ-11')

        when:
        registerTip(cloneDir, 'PROJ-11')
        def result = reader.read(cloneDir, 'PROJ-11')

        then:
        noExceptionThrown()
        (result as BranchStateResult.Shaped).shape() instanceof BranchShape.Delivered
    }

    def "FR3, FR16: a pre-contract tip (task.json without state.json) reports as Created, not an error"() {
        given: 'a task branch whose tip carries identity but no state file, as pre-contract branches do'
        taskRepository().createTask(new TaskContext('PROJ-12', UntrustedText.tracker('T'), UntrustedText.tracker('B'), []), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        def worktree = worktreeFor('PROJ-12')
        def stateFile = new File(worktree.toFile(), '.gnomish-task/state.json')
        if (stateFile.exists()) {
            runner.run(worktree, 'rm', '-f', '.gnomish-task/state.json')
            runner.run(worktree, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit', '-m', 'drop state')
        }

        when:
        registerTip(cloneDir, 'PROJ-12')
        def result = reader.read(cloneDir, 'PROJ-12')

        then:
        noExceptionThrown()
        (result as BranchStateResult.Shaped).shape() == new BranchShape.Run(new RunState.Created())
    }

    def "read-only guarantee (M3): reading a remote-only task branch creates no local branch, no worktree, leaves the clone clean"() {
        given: 'a bare origin carrying the task branch, and an observer clone that never ran createTask itself'
        def bare = initBareRepo(tempDir, 'ro-origin.git')
        def seedRepo = initWorkingRepo(tempDir, 'ro-seed-clone')
        new File(seedRepo.toFile(), 'a.txt').text = 'first'
        runner.run(seedRepo, 'add', 'a.txt')
        runner.run(seedRepo, '-c', 'user.email=a@b.c', '-c', 'user.name=a', 'commit', '-m', 'init')
        FixtureGitConfig.addRemote(seedRepo, 'origin', bare.toString())
        runner.run(seedRepo, 'push', 'origin', 'HEAD:refs/heads/main')

        def seedRegistered = RegisteredCloneFixture.registered(tempDir.resolve('ro-seed-worktrees'), seedRepo)
        new GitTaskRepository(runner, seedRegistered, ClaimEpochSource.NONE, new VirtualClock()).createTask(
                new TaskContext('PROJ-9', UntrustedText.tracker('T'), UntrustedText.tracker('B'), []), TaskStart.commit(seedRepo, 'HEAD'),
                TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))
        HostRoundPersistence.over(runner, seedRegistered.worktrees().resolve('PROJ-9'), 'PROJ-9', ClaimEpochSource.NONE)
                .persist('PROJ-9', RoundStates.recorded(new ToolTrace(new AttemptKey('PROJ-9', 'implement', 0), [
                    new ToolCall(0, 'bash', Instant.parse('2026-07-18T09:00:00Z'), Duration.ofMillis(50))
                ]).key()),
                new ToolTrace(new AttemptKey('PROJ-9', 'implement', 0), [
                    new ToolCall(0, 'bash', Instant.parse('2026-07-18T09:00:00Z'), Duration.ofMillis(50))
                ]))
        registerTip(seedRegistered.worktrees().resolve('PROJ-9'), 'PROJ-9')
        runner.run(seedRegistered.worktrees().resolve('PROJ-9'), 'push', 'origin', 'gnomish/PROJ-9', 'refs/gnomish-factory/PROJ-9')

        def observerClone = tempDir.resolve('ro-observer-clone')
        seedClone(tempDir, bare.toString(), observerClone, '--branch', 'main', '--single-branch')
        def observerWorktrees = tempDir.resolve('ro-observer-worktrees')
        def readerUnderTest = new BranchStateReader(runner, VirtualTimeGitRetries.gitInfrastructure())

        when:
        def result = readerUnderTest.read(observerClone, 'PROJ-9')

        then:
        result instanceof BranchStateResult.Found

        and: 'no local branch was created in the observer clone — only the remote-tracking ref from the narrow fetch'
        runner.run(observerClone, 'rev-parse', '--verify', '--quiet', 'refs/heads/gnomish/PROJ-9').exitCode() != 0

        and: 'the observer clone stayed on main with a clean working copy — no checkout happened'
        runner.run(observerClone, 'branch', '--show-current').stdout().forParsing().trim() == 'main'
        runner.run(observerClone, 'status', '--porcelain').stdout().forParsing().trim() == ''

        and: 'no worktree was materialized anywhere the reader could have created one'
        !observerWorktrees.toFile().exists()
    }
}
