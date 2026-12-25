package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.gitobjects.CommitIdentity
import com.github.oinsio.gnomish.gitobjects.GitObjects
import com.github.oinsio.gnomish.gittransfer.GitTransfer
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR18 of harden-verification-integrity (design D22 rule 2, D26): every commit that moves a task's
 * register over a non-empty range above it judges that whole range first, as a gnome range — a
 * lifecycle commit as much as a closing admission. On a real bare origin and a factory clone of it:
 * a range the clone took from origin and a range its own mid-round admission took.
 */
class RangeAboveRegisterSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'PROJ-1'
    static final String BRANCH = 'gnomish/PROJ-1'
    static final String HEAD = 'refs/heads/' + BRANCH
    static final String REGISTER = 'refs/gnomish-factory/PROJ-1'
    static final BasePin PIN = new BasePin('base', BaseRefKind.BRANCH, BaseRule.EXPLICIT_ARGUMENT)

    @TempDir
    Path tempDir

    Path origin
    Path clone
    RecordingGit git = new RecordingGit(new GitProcessRunner())
    GitObjectsTaskRepository repository

    /** An origin and a factory clone of it whose task is parked, its pair pushed. */
    def setup() {
        Path seed = initWorkingRepo(tempDir, 'seed')
        Files.writeString(seed.resolve('a.txt'), 'first')
        commitAll(seed, 'init')
        origin = initBareRepo(tempDir, 'origin.git')
        addRemote(seed, 'origin', origin.toString())
        gitOutput(seed, 'push', 'origin', 'HEAD:refs/heads/base')
        clone = tempDir.resolve('factory-clone')
        seedClone(tempDir, origin.toString(), clone)
        repository = new GitObjectsTaskRepository(
                GitObjects.open(clone.resolve('.git'), Files.createDirectories(tempDir.resolve('index'))),
                git,
                clone,
                new CommitIdentity('gnomish-factory', 'gnomish-factory@localhost'),
                Clock.fixed(Instant.ofEpochSecond(1_700_000_000L), ZoneOffset.UTC),
                ClaimEpochSource.NONE)
        repository.createTask(new TaskContext(TASK, UntrustedText.tracker('t'), UntrustedText.tracker('b'), []),
        TaskStart.commit(clone, 'refs/remotes/origin/base'), PIN, StartStates.at('implement'))
        repository.apply(TASK, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Escalated(StartStates.at('implement'), FinalContextFixture.ANY,
                new EscalationReport.AttemptsExhausted(1))), TrackerWrite.NONE))
        gitOutput(clone, 'push', 'origin', "${HEAD}:${HEAD}", "${REGISTER}:${REGISTER}")
    }

    /** A merge commit on origin's task branch above its register, as a pull request's "update branch" makes. */
    private String mergeAtOrigin() {
        def runner = new GitProcessRunner()
        Path work = tempDir.resolve('reviewer')
        seedClone(tempDir, origin.toString(), work)
        def who = [
            '-c',
            'user.email=r@b.c',
            '-c',
            'user.name=r'
        ] as String[]
        assert runner.run(work, 'checkout', '-q', '-b', 'side', 'origin/base').exitCode() == 0
        Files.writeString(work.resolve('side.txt'), 'side')
        assert runner.run(work, 'add', '-A').exitCode() == 0
        assert runner.run(work, (who + [
            'commit',
            '-q',
            '-m',
            'side work'
        ]) as String[]).exitCode() == 0
        assert runner.run(work, 'checkout', '-q', '-b', 'task', 'origin/' + BRANCH).exitCode() == 0
        assert runner.run(work, (who + [
            'merge',
            '-q',
            '--no-ff',
            '-m',
            'Merge base into task',
            'side'
        ]) as String[]).exitCode() == 0
        gitOutput(work, 'push', 'origin', "HEAD:${HEAD}")
        gitOutput(work, 'rev-parse', 'HEAD')
    }

    // Scenario: git/git-task-persistence / A foreign commit at origin is refused by the resume's first closing commit
    def "FR18: a merge commit origin holds above the register is refused by the resume's lifecycle commit"() {
        given: 'a merge commit pushed to origin, and the clone taking origin\'s line'
        def merge = mergeAtOrigin()
        ReplicaPairReconciler.forClone(git, clone, ClaimEpochSource.NONE).reconcile(TASK, BRANCH)
        def registered = gitOutput(clone, 'rev-parse', REGISTER)
        assert gitOutput(clone, 'rev-parse', HEAD) == merge

        when: 'the resume writes its first closing commit'
        repository.apply(TASK, new RunCommand.ReturnWithoutReply())

        then: 'the boundary violation names the commit and says the range was not admitted by this clone'
        def violation = thrown(RoundBoundaryViolationException)
        violation.message.contains(merge)
        violation.message.contains('not admitted by this clone')

        and: 'neither the branch nor the register moved'
        gitOutput(clone, 'rev-parse', HEAD) == merge
        gitOutput(clone, 'rev-parse', REGISTER) == registered
    }

    // Scenario: git/git-task-persistence / The abort of a refused range takes nothing from it
    def "FR18: the Aborted outcome over a refused range stands on the tip with the registered envelope"() {
        given:
        def merge = mergeAtOrigin()
        ReplicaPairReconciler.forClone(git, clone, ClaimEpochSource.NONE).reconcile(TASK, BRANCH)
        def registered = gitOutput(clone, 'rev-parse', REGISTER)

        when:
        repository.apply(TASK, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Aborted(StartStates.at('implement'), FinalContextFixture.ANY,
                new AttemptKey(TASK, 'implement', 0), UntrustedText.factory('range refused'))), TrackerWrite.OWED))

        then: 'the outcome commit stands on the tip, and the branch and the register both name it'
        def tip = gitOutput(clone, 'rev-parse', HEAD)
        gitOutput(clone, 'rev-parse', tip + '^') == merge
        gitOutput(clone, 'rev-parse', REGISTER) == tip

        and: 'its envelope is the registered one, the outcome recorded in it'
        gitOutput(clone, 'show', tip + ':.gnomish-task/state.json') ==
                gitOutput(clone, 'show', registered + ':.gnomish-task/state.json')
        gitOutput(clone, 'show', tip + ':.gnomish-task/task.json').contains('range refused')
    }

    // Scenario: git/git-task-persistence / A clean admitted range passes the resume
    def "FR18: a range the clone's own mid-round admission took passes the resume's lifecycle commit"() {
        given: "the task's round is open: the escalation consumed, the register at the resumed commit"
        repository.apply(TASK, new RunCommand.ReturnWithoutReply())
        def resumed = gitOutput(clone, 'rev-parse', REGISTER)

        and: 'a gnome commit admitted mid-round: the branch above the register'
        def admitted = admitMidRound()

        expect: 'a range above an open round (no round recorded yet) is its gnome range, not a foreign range (FR23)'
        new GitTaskBranches(new GitProcessRunner(), ClaimEpochSource.NONE, VirtualTimeGitRetries.gitInfrastructure())
                .classifyShape(clone, TASK) == new BranchShape.Run(new RunState.Created())
        gitOutput(clone, 'rev-parse', REGISTER) == resumed

        when: "the resume's lifecycle commit closes the round"
        repository.apply(TASK, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Paused(StartStates.at('implement'), FinalContextFixture.ANY, 'implement')), TrackerWrite.NONE))

        then: 'the commit lands on the tip, and the branch and the register both name it'
        def tip = gitOutput(clone, 'rev-parse', HEAD)
        gitOutput(clone, 'rev-parse', tip + '^') == admitted
        gitOutput(clone, 'rev-parse', REGISTER) == tip
    }

    // Scenario: git/git-task-persistence / A closing commit on the register inspects nothing
    def "FR18: a closing commit while the tip is the registered commit runs no range inspection"() {
        given:
        assert gitOutput(clone, 'rev-parse', HEAD) == gitOutput(clone, 'rev-parse', REGISTER)
        git.calls.clear()

        when:
        repository.apply(TASK, new RunCommand.ReturnWithoutReply())

        then: 'the commit landed, and no git invocation walked a range'
        gitOutput(clone, 'rev-parse', REGISTER) == gitOutput(clone, 'rev-parse', HEAD)
        !git.calls.any { it.first() == 'log' }
        !git.calls.any { it.first() == 'merge-base' }
    }

    /** One gnome commit, harvested into the quarantine and admitted mid-round by the clone. */
    private String admitMidRound() {
        def runner = new GitProcessRunner()
        def box = new LocalBoxEnvironment(clone, Files.createDirectories(tempDir.resolve('box')))
        box.materialize(BRANCH, null)
        Files.writeString(box.workingCopy.resolve('gnome.txt'), 'gnome work')
        gitOutput(box.workingCopy, 'add', '-A')
        gitOutput(box.workingCopy, 'commit', '-q', '-m', 'gnome work')
        def top = gitOutput(box.workingCopy, 'rev-parse', 'HEAD')
        box.harvest()
        def admission = new HarvestAdmission(runner, clone)
        def range = admission.admit(TASK, admission.quarantined(TASK),
                AdmissionRule.midRound(new AttemptKey(TASK, 'implement', 0), RoundToken.of('a' * 40)))
        assert range instanceof AdmittedRange.Admitted
        assert gitOutput(clone, 'rev-parse', HEAD) == top
        top
    }

    /** The production runner, every argv it was handed recorded. */
    static final class RecordingGit implements GitRunner {
        final List<List<String>> calls = [].asSynchronized()
        private final GitRunner real

        RecordingGit(GitRunner real) {
            this.real = real
        }

        @Override
        GitCommandResult run(Path cwd, String... args) {
            calls << (args as List)
            real.run(cwd, args)
        }

        @Override
        GitCommandResult run(Path cwd, GitTransfer transfer) {
            real.run(cwd, transfer)
        }

        @Override
        GitCommandResult run(Path cwd, RefTransaction transaction) {
            real.run(cwd, transaction)
        }
    }
}
