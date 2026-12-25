package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.git.BranchAdoption
import com.github.oinsio.gnomish.app.port.git.BranchLocation
import com.github.oinsio.gnomish.app.port.git.BranchStateResult
import com.github.oinsio.gnomish.app.port.git.CloneRefFormatRefusedException
import com.github.oinsio.gnomish.app.port.git.DeliveredBranchState
import com.github.oinsio.gnomish.app.port.git.DeliveredRecord
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR12b of split-into-modules: {@code GitTaskBranches} is the branch-side delegation facade the
 * application layer binds as {@code TaskBranchGit}. It holds no logic — every method forwards to
 * the collaborator that already implemented it — so this spec asserts exactly that: each port
 * method reaches its collaborator and hands back what the collaborator produced.
 *
 * <p>Task 8.1 of split-into-modules is why it exists as a spec of its own. Per-module mutation
 * scoping means a module's classes must be covered by that module's own specs, and until now the
 * only thing driving this facade was the composition root's run-assembly integration suites in
 * {@code :bootstrap} — a different module's test task, invisible to {@code :adapters:pitest}.
 */
class GitTaskBranchesSpec extends Specification implements BareGitRepoFixture, TaskSeedFixture {

    @TempDir
    Path tempDir

    GitProcessRunner runner = new GitProcessRunner()
    def branches = new GitTaskBranches(runner, ClaimEpochSource.NONE, VirtualTimeGitRetries.gitInfrastructure())
    Path cloneDir
    RegisteredClone registeredClone

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'clone')
        Files.writeString(cloneDir.resolve('a.txt'), 'first')
        commitAll(cloneDir, 'init')
        registeredClone = RegisteredCloneFixture.registered(tempDir.resolve('home'), cloneDir)
    }

    // FR6 of own-git-invocation-policy: the port method is the ref-backend check alone — a
    // reftable clone passes and its configuration is left byte-identical.
    def "requireRefFormat delegates to FactoryCloneRefFormat — a reftable clone passes, its config untouched"() {
        given:
        byte[] configBefore = Files.readAllBytes(cloneDir.resolve('.git/config'))

        when:
        branches.requireRefFormat(cloneDir)

        then:
        noExceptionThrown()
        Files.readAllBytes(cloneDir.resolve('.git/config')) == configBefore
    }

    def "requireRefFormat refuses a clone on the files backend"() {
        given:
        Path filesClone = tempDir.resolve('files-clone')
        assert runner.run(tempDir, 'init', '-q', '--ref-format=files', filesClone.toString()).exitCode() == 0

        when:
        branches.requireRefFormat(filesClone)

        then:
        thrown(CloneRefFormatRefusedException)
    }

    def "ensureLocalTaskBranch delegates to ContainerResumeBranch — present locally is usable, absent everywhere is not"() {
        given:
        seedTask('PROJ-1')
        runner.run(cloneDir, 'checkout', '-q', 'main')

        expect:
        branches.ensureLocalTaskBranch(cloneDir, 'PROJ-1') == new BranchAdoption.AlreadyLocal('PROJ-1')
        branches.ensureLocalTaskBranch(cloneDir, 'NO-SUCH') == new BranchAdoption.Nowhere()
    }

    def "ensureLocalTaskBranch materializes the local branch from the remote-tracking ref"() {
        given: 'a clone whose task branch exists only on origin'
        def bare = initBareRepo(tempDir, 'origin.git')
        seedTask('PROJ-2')
        FixtureGitConfig.addRemote(cloneDir, 'origin', bare.toString())
        runner.run(cloneDir, 'push', 'origin', 'gnomish/PROJ-2')
        runner.run(cloneDir, 'checkout', '-q', 'main')
        // The seeded worktree holds the branch checked out, so `branch -D` would refuse: drop the ref itself.
        assert runner.run(cloneDir, 'update-ref', '-d', 'refs/heads/gnomish/PROJ-2').exitCode() == 0

        when:
        def usable = branches.ensureLocalTaskBranch(cloneDir, 'PROJ-2')

        then: 'FR7 of fix-terminal-receipt-convergence: the head is adopted at the tracking tip'
        usable == new BranchAdoption.Adopted('PROJ-2')
        runner.run(cloneDir, 'rev-parse', 'refs/heads/gnomish/PROJ-2').stdout().forParsing().trim() ==
                runner.run(bare, 'rev-parse', 'refs/heads/gnomish/PROJ-2').stdout().forParsing().trim()
    }

    // FR8 of fix-terminal-receipt-convergence: the adoption over a caller's own location is the
    // same owner's, with no second lookup.
    def "adopt delegates to TaskBranchAdoption over the location it is handed"() {
        given:
        seedTask('PROJ-4')

        expect:
        branches.adopt(cloneDir, 'PROJ-4', branches.locate(cloneDir, 'PROJ-4')) == new BranchAdoption.AlreadyLocal('PROJ-4')
        branches.adopt(cloneDir, 'NO-SUCH', new BranchLocation.NotFound()) == new BranchAdoption.Nowhere()
    }

    def "locate delegates to TaskBranchLocator and returns its verdict"() {
        given:
        seedTask('PROJ-3')

        expect:
        branches.locate(cloneDir, 'PROJ-3') instanceof BranchLocation.Local
        branches.locate(cloneDir, 'NO-SUCH') instanceof BranchLocation.NotFound
    }

    // FR1, FR2 of harden-task-branch-contract: the facade is where the located ref meets the
    // classifier, so every take, resume and reconcile path asks one question and gets one name.
    def "FR2: classifyShape names the located tip through the one classifier"() {
        given: 'a started task whose state records no round yet'
        startTask('PROJ-9')

        expect:
        branches.classifyShape(cloneDir, 'PROJ-9') == new BranchShape.Run(new RunState.Created())

        and: 'a branch that exists nowhere is Bare — the shape the take routes to a fresh claim'
        branches.classifyShape(cloneDir, 'NO-SUCH') instanceof BranchShape.Bare
    }

    def "FR2: a recorded park is named Parked, and a Completed tip still holding its envelope CompletedUncleaned"() {
        given:
        seedTask('PROJ-10')
        def repository = new GitTaskRepository(runner, registeredClone, ClaimEpochSource.NONE, new VirtualClock())
        repository.apply('PROJ-10', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Paused(StartStates.at('implement'), FinalContextFixture.ANY, 'implement')), TrackerWrite.OWED))
        registerTip(cloneDir, 'PROJ-10')

        expect:
        branches.classifyShape(cloneDir, 'PROJ-10') == new BranchShape.Run(new RunState.Parked())

        and: 'the outcome commit without its cleanup behind it is the kill-window shape, not delivery'
        seedTask('PROJ-11')
        repository.apply('PROJ-11', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(StartStates.at('implement'), FinalContextFixture.ANY)), TrackerWrite.OWED))
        registerTip(cloneDir, 'PROJ-11')
        branches.classifyShape(cloneDir, 'PROJ-11') == new BranchShape.Run(new RunState.CompletedUncleaned())
    }

    def "list delegates to TaskBranchLister and returns the rows it found"() {
        given:
        seedTask('PROJ-4')

        when:
        def rows = branches.list(cloneDir)

        then:
        rows*.taskId() == ['PROJ-4']
    }

    def "readState delegates to BranchStateReader and returns its result"() {
        given:
        seedTask('PROJ-5')

        expect:
        branches.readState(cloneDir, 'PROJ-5') instanceof BranchStateResult.Found
        branches.readState(cloneDir, 'NO-SUCH') instanceof BranchStateResult.NotFound
    }

    def "readDelivered delegates to DeliveredBranchReader and returns the recovered delivery"() {
        given: 'a delivered task branch, whose tip no longer carries the state files'
        def finalState = seedTask('PROJ-6')
        new GitTaskRepository(runner, registeredClone, ClaimEpochSource.NONE, new VirtualClock())
                .apply('PROJ-6', new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Completed(finalState, FinalContextFixture.ANY)), TrackerWrite.OWED))

        when:
        DeliveredBranchState delivered = (branches.readDelivered(cloneDir, 'PROJ-6') as DeliveredRecord.Read).state()

        then:
        delivered.context().taskId() == 'PROJ-6'
        delivered.finalState() == finalState
    }

    def "pushClosingBestEffort is the closing push — the branch lands on origin"() {
        given:
        def bare = initBareRepo(tempDir, 'push-origin.git')
        seedTask('PROJ-7')
        def worktree = worktreeFor('PROJ-7')
        FixtureGitConfig.addRemote(worktree, 'origin', bare.toString())

        when:
        branches.pushClosingBestEffort(worktree, 'PROJ-7')

        then:
        runner.run(bare, 'rev-parse', '--verify', 'gnomish/PROJ-7').exitCode() == 0
    }
}
