package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.console.ConsoleIO
import com.github.oinsio.gnomish.app.port.console.fake.ScriptedConsoleIO
import com.github.oinsio.gnomish.app.port.git.BranchAdoption
import com.github.oinsio.gnomish.app.port.git.OperatorAdmission
import com.github.oinsio.gnomish.app.port.git.OperatorAdmission.Delivery
import com.github.oinsio.gnomish.app.port.git.OperatorAdmissionGit
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.git.TaskWorktreeGit
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import org.springframework.boot.DefaultApplicationArguments
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR22, UX5 of harden-verification-integrity (design D27): {@code gnomish admit <task>} reconciles
 * as a resume of the task does — through the task's worktree when the clone has one, through the
 * clone's refs otherwise — before its write half reads the pair, then prints one line and exits by
 * what it found: a landed admission exits 0, a refusal 15, a pair origin did not take 16.
 */
class AdmitCommandSpec extends Specification {

    static final String R = 'a' * 40
    static final String T = 'b' * 40
    static final String A = 'c' * 40
    static final OperatorAdmission.PairRefs REFS =
    new OperatorAdmission.PairRefs('refs/heads/gnomish/PROJ-1', 'refs/gnomish-factory/PROJ-1')

    @TempDir
    Path tempDir

    TaskBranchGit branches = Mock()
    TaskWorktreeGit worktrees = Mock()
    OperatorAdmissionGit admission = Mock()
    ScriptedConsoleIO console = new ScriptedConsoleIO()
    Path cloneDir

    private AdmitCommand command() {
        cloneDir = Files.createDirectories(tempDir.resolve('clone'))
        def clone = RegisteredCloneFixture.unregistered(tempDir.resolve('home'), cloneDir)
        new AdmitCommand(new TaskGit(Stub(TaskStoreGit), branches, worktrees, new ClaimEpochBook()), admission,
                RegisteredCloneFixture.scope(clone), console)
    }

    private static DefaultApplicationArguments args(String... more) {
        new DefaultApplicationArguments((['admit', '--dir=/tmp/x'] + (more as List)) as String[])
    }

    def "FR22: a task with a worktree is reconciled through it, the ref format checked first"() {
        given:
        def command = command()
        def worktree = tempDir.resolve('wt')

        when:
        command.run(args('PROJ-1'))

        then:
        1 * branches.requireRefFormat(cloneDir)

        then:
        1 * worktrees.existingWorktree(_, 'PROJ-1') >> Optional.of(worktree)
        1 * worktrees.reconcile(worktree, 'PROJ-1', 'gnomish/PROJ-1')
        0 * branches.ensureLocalTaskBranch(_, _)

        then:
        1 * admission.admit(cloneDir, 'PROJ-1') >> new OperatorAdmission.Admitted(R, T, A, new Delivery.Delivered())
        console.printed == [
            "admitted task PROJ-1: the range ${R}..${T} is closed by the factory's commit ${A},"
            + ' written to the branch and the register together; origin holds the pair' + ConsoleIO.LINE_END
        ]
    }

    def "FR22: a task with no worktree is reconciled through the clone's refs"() {
        given:
        def command = command()

        when:
        command.run(args('PROJ-1'))

        then:
        1 * worktrees.existingWorktree(_, 'PROJ-1') >> Optional.empty()
        0 * worktrees.reconcile(_, _, _)
        1 * branches.ensureLocalTaskBranch(cloneDir, 'PROJ-1') >> new BranchAdoption.AlreadyLocal('PROJ-1')

        then:
        1 * admission.admit(cloneDir, 'PROJ-1') >> new OperatorAdmission.Admitted(R, T, A, new Delivery.NoOrigin())
        console.printed[0].endsWith('the clone has no origin, so nothing was pushed' + ConsoleIO.LINE_END)
    }

    def "FR22: a task no branch exists for is not found, and nothing is admitted"() {
        given:
        def command = command()
        worktrees.existingWorktree(_, _) >> Optional.empty()
        branches.ensureLocalTaskBranch(_, _) >> new BranchAdoption.Nowhere()

        when:
        command.run(args('PROJ-1'))

        then:
        thrown(TaskNotFoundException)
        0 * admission.admit(_, _)
        console.printed == [
            'task not found: PROJ-1' + ConsoleIO.LINE_END
        ]
    }

    def "FR22: #found exits #code with its line"() {
        given:
        def command = command()
        worktrees.existingWorktree(_, _) >> Optional.empty()
        branches.ensureLocalTaskBranch(_, _) >> new BranchAdoption.AlreadyLocal('PROJ-1')
        admission.admit(_, _) >> result

        when:
        command.run(args('PROJ-1'))

        then:
        def stopped = thrown(AdmissionStoppedException)
        stopped.exitCode() == code
        console.printed.size() == 1
        console.printed[0].contains(line)

        where:
        found | result | code | line
        'a parked task, nothing above' | new OperatorAdmission.NothingAbove(new BranchShape.Run(new RunState.Parked()), R, new Delivery.Delivered()) | 15 | "no admission for task PROJ-1: it awaits a human (Parked) with nothing above its factory register ${R}; origin holds the pair"
        'an aborted task, nothing above' | new OperatorAdmission.NothingAbove(new BranchShape.Run(new RunState.Aborted()), R, new Delivery.Delivered()) | 15 | "no admission for task PROJ-1: its run was aborted (Aborted) with nothing above its factory register ${R}; origin holds the pair"
        'a task awaiting no human' | new OperatorAdmission.NotAwaiting(new BranchShape.Run(new RunState.InProgress())) | 15 | 'no admission for task PROJ-1: it awaits no human — its branch classifies as InProgress; an admission closes only commits pushed onto the branch of a task that awaits a human'
        'a range that fails' | new OperatorAdmission.RangeRefused(R, T, REFS, UntrustedText.factory("commit ${T} has a second parent")) | 15 | "no admission for task PROJ-1: commit ${T} has a second parent; nothing moved — remove the range from origin's branch (git push --atomic --force-with-lease=gnomish/PROJ-1:${T} origin ${R}:refs/heads/gnomish/PROJ-1 ${R}:refs/gnomish-factory/PROJ-1) and push the edits again as ordinary commits"
        'an undelivered admission' | new OperatorAdmission.Admitted(R, T, A, new Delivery.Undelivered(UntrustedText.factory('rejected'))) | 16 | 'the push to origin did not land (rejected) — nothing was forced; run `gnomish admit PROJ-1` again to deliver it'
        'an undelivered rerun' | new OperatorAdmission.NothingAbove(new BranchShape.Run(new RunState.AwaitingApproval()), R, new Delivery.Undelivered(UntrustedText.factory('rejected'))) | 16 | 'it awaits a human (AwaitingApproval)'
    }

    def "FR22: #why is a usage error raised before anything is read"() {
        given:
        def command = command()

        when:
        command.run(new DefaultApplicationArguments(argv as String[]))

        then:
        def refused = thrown(UsageException)
        refused.message.contains(message)
        0 * branches._
        0 * worktrees._
        0 * admission._

        where:
        why | argv | message
        'a missing task id' | ['admit', '--dir=/tmp/x'] | 'the task id is required'
        'an unknown option' | [
            'admit',
            '--dir=/tmp/x',
            '--json',
            'PROJ-1'
        ] | "unknown option --json for 'gnomish admit'"
        'the task as a flag' | [
            'admit',
            '--dir=/tmp/x',
            '--task=PROJ-1'
        ] | 'the task id is positional'
    }
}
