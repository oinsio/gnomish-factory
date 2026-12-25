package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.app.port.git.GitSalvageFailedException
import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.subprocess.Termination
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR8, UX2 of fix-torn-pair-read, NFR-R2 of fix-envelope-medium (design D7 of fix-torn-pair-read): the
 * two readings a write begins with, the pair and the tree of the registered commit, are refused by one
 * rule. A reading that was cut off established nothing and leaves the write as it is. A reading git
 * refused is a failed step of the write and leaves as the write's own failure. The repositories are
 * real; a cut-off is scripted, because no real repository can be asked for one.
 */
class WriteReadingRefusalSpec extends Specification implements RegisteredRoundFixture {

    private static final Closure<Boolean> TREE_READ = { List<String> argv ->
        argv.first() == 'ls-tree'
    }

    private static final Closure APPLY = { WriteReadingRefusalSpec s, GitRunner git ->
        s.repository(git).apply(TASK, escalation())
    }
    private static final Closure CONFIRM = { WriteReadingRefusalSpec s, GitRunner git ->
        s.repository(git).confirmTerminalWrite(TASK)
    }
    private static final Closure CLEANUP = { WriteReadingRefusalSpec s, GitRunner git ->
        s.repository(git).finishCleanup(TASK)
    }
    private static final Closure PERSIST = { WriteReadingRefusalSpec s, GitRunner git ->
        s.persist(git)
    }
    private static final Closure SNAPSHOT = { WriteReadingRefusalSpec s, GitRunner git ->
        s.snapshot(git)
    }
    private static final Closure SALVAGE = { WriteReadingRefusalSpec s, GitRunner git ->
        new WorktreeSalvage(git, s.worktree(), ClaimEpochSource.NONE).salvage(TASK)
    }
    private static final Closure IMPORT = { WriteReadingRefusalSpec s, GitRunner git ->
        SalvageImports.over(s.cloneDir, git).importHarvested(TASK)
    }
    private static final Closure BARE_OBJECTS = { WriteReadingRefusalSpec s, GitRunner git ->
        s.overBareObjects(git).apply(TASK, escalation())
    }
    private static final Closure ADMIT = { WriteReadingRefusalSpec s, GitRunner git ->
        new GitOperatorAdmission(git, new VirtualClock()).admit(s.cloneDir, TASK)
    }

    @TempDir
    Path tempDir

    def setup() {
        setupRegisteredRound()
        gitOutput(cloneDir, 'update-ref', FactoryRegisterRefs.quarantine(TASK).name(), TIP_REF)
        Files.writeString(worktree().resolve('left.txt'), 'half-done work')
    }

    def "NFR-R2: #write whose reading of the pair ended #end leaves with the bare refusal and writes nothing"() {
        given:
        def before = written()
        def git = new OneStepAnswers(runner, PairReading.of(TASK), GitCommandResult.of(0, '', '', end))

        when:
        call(this, git)

        then:
        def refusal = thrown(BranchTipUnavailableException)
        refusal.cutOff().get() == end.name()
        written() == before

        where:
        write | call | end
        'an outcome record' | APPLY | Termination.INTERRUPTED
        'an outcome record' | APPLY | Termination.TIMED_OUT
        'a write confirmation' | CONFIRM | Termination.INTERRUPTED
        'a cleanup' | CLEANUP | Termination.INTERRUPTED
        'a round commit' | PERSIST | Termination.INTERRUPTED
        'a snapshot' | SNAPSHOT | Termination.INTERRUPTED
        'a salvage' | SALVAGE | Termination.INTERRUPTED
        'a salvage out of a box' | IMPORT | Termination.INTERRUPTED
        'a salvage out of a box' | IMPORT | Termination.TIMED_OUT
        'an outcome record over bare objects' | BARE_OBJECTS | Termination.INTERRUPTED
        'an operator admission' | ADMIT | Termination.INTERRUPTED
    }

    def "NFR-R2: the first commit of a task whose reading of the pair was cut off leaves with the bare refusal"() {
        given:
        def git = new OneStepAnswers(runner, PairReading.of('PROJ-2'), GitCommandResult.of(0, '', '', Termination.INTERRUPTED))

        when:
        repository(git).createTask(new TaskContext('PROJ-2', UntrustedText.tracker('t'), UntrustedText.tracker('b'), []),
        TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('implement'))

        then:
        thrown(BranchTipUnavailableException)
        runner.run(cloneDir, 'show-ref', '--exists', FactoryRegisterRefs.of('PROJ-2').name()).exitCode() == 2
    }

    def "NFR-R2: #write whose reading of the registered tree was cut off leaves with the bare refusal and writes nothing"() {
        given:
        def before = written()
        def git = new OneStepAnswers(runner, TREE_READ, GitCommandResult.of(0, '', '', Termination.INTERRUPTED))

        when:
        call(this, git)

        then:
        def refusal = thrown(BranchTipUnavailableException)
        refusal.cutOff().get() == 'INTERRUPTED'
        written() == before

        where:
        write | call
        'an outcome record' | APPLY
        'a write confirmation' | CONFIRM
        'a round commit' | PERSIST
        'a snapshot' | SNAPSHOT
        'a salvage' | SALVAGE
    }

    def "UX2: #write whose registered tree the clone does not hold fails as its own failure, in git's words"() {
        given: 'a commit of the gnome above the register, and the tree of the registered commit gone'
        def registered = registeredId(cloneDir, TASK)
        commit(worktree(), 'work.txt', 'done')
        def tree = gitOutput(cloneDir, 'rev-parse', registered + '^{tree}')
        Files.delete(cloneDir.resolve('.git/objects').resolve(tree.take(2)).resolve(tree.drop(2)))
        def before = written()

        when:
        call(this, runner)

        then: 'the message names the step, the command, its exit and its words; the refusal is the cause'
        def failure = thrown(RuntimeException)
        failure.class == outer
        failure.message.contains('(' + step.replace('<commit>', registered) + ')')
        failure.message.contains('could not read ' + registered + ': git ls-tree exited 128')
        failure.message.contains('fatal: not a tree object')
        (failure.cause as BranchTipUnavailableException).cutOff().empty

        and:
        written() == before

        where:
        write | call | outer | step
        'an outcome record' | APPLY | GitTaskRepositoryException | 'restoring the factory-owned paths'
        'a write confirmation' | CONFIRM | GitTaskRepositoryException | 'restoring the factory-owned paths'
        'a round commit' | PERSIST | GitPersistFailedException | 'git ls-tree <commit>'
        'a snapshot' | SNAPSHOT | GitPersistFailedException | 'git ls-tree <commit>'
        'a salvage' | SALVAGE | GitSalvageFailedException | 'git ls-tree <commit>'
    }

    // The pair is read before the boundary is judged and before the salvage asks for leftovers, so a
    //     task with no branch is a failed write and neither a gnome's violation nor a silent success.
    def "FR8: #write fails and writes nothing when the task's branch is gone and the worktree stands on another, #register"() {
        given: 'a worktree with no leftovers on a branch of its own'
        Files.delete(worktree().resolve('left.txt'))
        gitOutput(worktree(), 'checkout', '-q', '-b', 'elsewhere')
        gone.each { gitOutput(cloneDir, 'update-ref', '-d', it) }
        def before = written()

        when:
        call(this, runner)

        then:
        def failure = thrown(RuntimeException)
        failure.class == outer
        failure.message.contains('(git show-ref ' + TIP_REF + ')')
        failure.message.contains('could not read ' + TIP_REF + ': git show-ref exited ')
        (failure.cause as BranchTipUnavailableException).cutOff().empty

        and: 'no ref moved, and the worktree is as it was'
        written() == before
        gitOutput(worktree(), 'symbolic-ref', 'HEAD') == 'refs/heads/elsewhere'
        gitOutput(worktree(), 'status', '--porcelain').blank

        where:
        write | call | outer | register | gone
        'a round commit' | PERSIST | GitPersistFailedException | 'its register held' | [TIP_REF]
        'a round commit' | PERSIST | GitPersistFailedException | 'its register gone too' | [
            TIP_REF,
            'refs/gnomish-factory/PROJ-1'
        ]
        'a salvage' | SALVAGE | GitSalvageFailedException | 'its register held' | [TIP_REF]
        'a salvage' | SALVAGE | GitSalvageFailedException | 'its register gone too' | [
            TIP_REF,
            'refs/gnomish-factory/PROJ-1'
        ]
        'a salvage out of a box' | IMPORT | GitSalvageFailedException | 'its register held' | [TIP_REF]
        'a salvage out of a box' | IMPORT | GitSalvageFailedException | 'its register gone too' | [
            TIP_REF,
            'refs/gnomish-factory/PROJ-1'
        ]
    }

    /** Every ref of the clone with its value, and the working tree's state: what a write could change. */
    private List<String> written() {
        [
            gitOutput(cloneDir, 'for-each-ref', '--format=%(refname) %(objectname)'),
            gitOutput(worktree(), 'status', '--porcelain')
        ]
    }

    private GitTaskRepository repository(GitRunner git) {
        new GitTaskRepository(git, registeredClone, ClaimEpochSource.NONE, new VirtualClock())
    }

    private GitObjectsTaskRepository overBareObjects(GitRunner git) {
        def objects = GitObjects.open(cloneDir.resolve('.git'), Files.createDirectories(tempDir.resolve('index')))
        new GitObjectsTaskRepository(objects, git, cloneDir, new VirtualClock(), ClaimEpochSource.NONE)
    }

    private void persist(GitRunner git) {
        def key = new AttemptKey(TASK, 'implement', 1)
        HostRoundPersistence.over(git, worktree(), TASK, ClaimEpochSource.NONE)
                .persist(TASK, RoundStates.recorded(key), new ToolTrace(key, []))
    }

    private void snapshot(GitRunner git) {
        def opened = RoundToken.of(gitOutput(worktree(), 'rev-parse', 'HEAD'))
        new WorktreeSnapshot(git, worktree(), TASK, ClaimEpochSource.NONE)
                .commit(new SnapshotOrder(new AttemptKey(TASK, 'implement', 1), opened, 'gnomish: snapshot implement#1', []))
    }

    private static RunCommand escalation() {
        new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(StartStates.at('implement'),
                FinalContextFixture.ANY, new EscalationReport.AttemptsExhausted(3))), TrackerWrite.NONE)
    }
}
