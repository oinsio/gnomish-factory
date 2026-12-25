package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.gittransfer.GitInvocation
import com.github.oinsio.gnomish.subprocess.Termination
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR1, NFR-S1 of fix-lifecycle-push (design D2); FR13 of tighten-spec-contract; FR21 of
 * harden-verification-integrity (design D25): the one push command every push point in the factory
 * runs — the task branch and its register in one atomic push, each under its exact refspec, never a
 * force flag — handing its raw result back rather than deciding anything about it. FR4 of
 * fix-torn-pair-read (design D3): it sends the ids of one reading of the pair, and a pair it could
 * not read is a failed result that sent nothing.
 */
class ClosingPushSpec extends Specification implements BareGitRepoFixture, RegisteredBranchFixture {

    @TempDir
    Path tempDir

    private final GitProcessRunner runner = new GitProcessRunner()
    private static final String TASK = 'task-1'
    private static final String BRANCH = 'gnomish/task-1'
    private static final String REGISTER = 'refs/gnomish-factory/task-1'

    /** The scripted pair: a tip and a register that differ, so ids that changed places are red. */
    private static final String TIP = 'a1' * 20
    private static final String REGISTERED = 'b2' * 20

    private Path clone
    private Path origin

    def setup() {
        clone = initWorkingRepo(tempDir, 'clone')
        Files.writeString(clone.resolve('a.txt'), 'base')
        commitAll(clone, 'base')
        origin = initBareRepo(tempDir, 'origin.git')
        addRemote(clone, 'origin', origin.toString())
        gitOutput(clone, 'checkout', '-b', BRANCH)
        registerTip(clone, TASK)
    }

    private String localTip() {
        gitOutput(clone, 'rev-parse', 'HEAD').trim()
    }

    def "pushes the branch and the register to the identically named refs on origin and reports success"() {
        when:
        def result = new ClosingPush(runner).push(clone, TASK)

        then:
        result.exitCode() == 0
        gitOutput(origin, 'rev-parse', BRANCH).trim() == localTip()
        gitOutput(origin, 'rev-parse', REGISTER).trim() == localTip()
    }

    // Design D2 of fix-lifecycle-push: the refspecs are EXPLICIT, never a bare branch name leaning on
    // git's implicit refspec inference (which `push.default` can redirect) and never a forced
    // `+`-prefixed one. Asserted over the argv itself through the runner's port (design D27 of
    // supervise-daemon-loops-and-embed-dashboard): pushing successfully proves the command works,
    // not that it is spelled this way. The runner adds its own stall-detection options in front, a
    // push being a network command (FR4 of bound-subprocess-commands), pinned by its own specs; the
    // argv handed to it is this class's.
    // Scenario: git/git-task-persistence / Push names exactly the task branch
    def "FR21: the command is the atomic push of exactly the task branch and its register"() {
        given: 'a git whose push succeeds, over a clone whose branch stands above its register'
        def git = new ScriptedGit().showsPair(TIP, REGISTERED).answer(['push'], 0)

        when:
        new ClosingPush(git).push(clone, TASK)

        then: 'one git process before the send, the reading of the two ids, and none after it'
        git.calls()*.command()*.first() == ['show-ref', 'push']

        and: 'one push: the tip id to the branch, the register id to the register, atomically, never forced'
        git.calls(['push'])*.argv == [
            GitInvocation.configPairs() + [
                'push',
                '--atomic',
                '--no-follow-tags',
                '--no-recurse-submodules',
                '--end-of-options',
                'origin',
                "${TIP}:refs/heads/${BRANCH}".toString(),
                "${REGISTERED}:${REGISTER}".toString()
            ]
        ]
    }

    // The production shape (FR1 of fix-lifecycle-push): a host-mode lifecycle push runs from the
    // CLONE, whose HEAD is on the project's default branch — the task branch is checked out in a
    // linked worktree, or in no worktree at all. The push must therefore deliver a branch that is
    // not HEAD, which only the explicit refspec does.
    def "pushes a task branch the pushing repo does not have checked out"() {
        given:
        def branchTip = localTip()
        gitOutput(clone, 'checkout', '-q', '-')

        when:
        def result = new ClosingPush(runner).push(clone, TASK)

        then:
        result.exitCode() == 0
        gitOutput(origin, 'rev-parse', BRANCH).trim() == branchTip
        gitOutput(origin, 'rev-parse', REGISTER).trim() == branchTip
    }

    def "a rejected push is reported, not forced through, and moves neither ref"() {
        given: 'origin already carries a commit the local branch does not'
        def otherClone = tempDir.resolve('other-clone')
        seedClone(tempDir, origin.toString(), otherClone, '-q')
        gitOutput(otherClone, 'checkout', '-q', '-b', BRANCH)
        Files.writeString(otherClone.resolve('divergent.txt'), 'someone else')
        commitAll(otherClone, 'divergent')
        gitOutput(otherClone, 'push', 'origin', "${BRANCH}:${BRANCH}")
        def remoteTipBefore = gitOutput(origin, 'rev-parse', BRANCH).trim()

        when:
        def result = new ClosingPush(runner).push(clone, TASK)

        then:
        result.exitCode() != 0
        gitOutput(origin, 'rev-parse', BRANCH).trim() == remoteTipBefore
        runner.run(origin, 'rev-parse', '--verify', '--quiet', REGISTER).exitCode() != 0
    }

    // Scenario: git/git-task-persistence / A register that would move backwards rejects the whole push
    def "FR4: a register that is not a fast-forward of origin's moves neither ref"() {
        given: 'origin holds a closing commit with its register'
        def first = localTip()
        Files.writeString(clone.resolve('a.txt'), 'closed')
        commitAll(clone, 'closing commit')
        registerTip(clone, TASK)
        def closed = localTip()
        assert new ClosingPush(runner).push(clone, TASK).succeeded()

        and: "the clone's branch moved on, and its register stands behind origin's"
        Files.writeString(clone.resolve('a.txt'), 'gnome work')
        commitAll(clone, 'gnome work')
        gitOutput(clone, 'update-ref', REGISTER, first)

        when:
        def result = new ClosingPush(runner).push(clone, TASK)

        then: "the result is origin's refusal"
        !result.succeeded()
        result.termination() == Termination.EXITED
        result.stderr().forParsing().contains('non-fast-forward')

        and:
        gitOutput(origin, 'rev-parse', BRANCH) == closed
        gitOutput(origin, 'rev-parse', REGISTER) == closed
    }

    // Scenario: git/git-task-persistence / A clone without a register pushes nothing
    def "FR4: a clone without a register sends nothing and reports a failed push that names the register"() {
        given:
        gitOutput(clone, 'update-ref', '-d', REGISTER)

        when:
        def result = new ClosingPush(runner).push(clone, TASK)

        then:
        !result.succeeded()
        result.termination() == Termination.EXITED
        result.stderr().forLog() == "the clone holds no register ${REGISTER}, so nothing was sent to origin"

        and:
        gitOutput(origin, 'for-each-ref').isEmpty()
    }

    // The second process runs only here: a register git printed is not asked for (design D1).
    def "FR4: a clone without a register is asked for the two ids, for the register's presence, and for the confirmation that it is missing"() {
        given: 'a git that answers no other question'
        def git = new ScriptedGit().showsNoRegister(TIP)

        when:
        def result = new ClosingPush(git).push(clone, TASK)

        then:
        !result.succeeded()
        git.calls()*.argv == [
            [
                'show-ref',
                "refs/heads/${BRANCH}".toString(),
                REGISTER
            ],
            [
                'show-ref',
                '--exists',
                REGISTER
            ],
            [
                'show-ref',
                '--exists',
                'main-worktree/HEAD'
            ]
        ]
    }

    // Each call of the reading can be the one that did not answer, and a fence re-attempts a push
    //     that exited and never one that was cut off.
    def "FR4: a register whose presence is not established sends nothing: #ending"() {
        given: 'a reading that printed the branch alone'
        def git = new ScriptedGit()
                .answer(['show-ref', '--exists'], exists)
                .answers(['show-ref'], GitCommandResult.of(0, "${TIP} refs/heads/${BRANCH}\n", ''), second)
                .answer(['push'], 0)

        when:
        def result = new ClosingPush(git).push(clone, TASK)

        then:
        !result.succeeded()
        result.termination() == termination
        result.stderr().forLog().contains(said)

        and:
        git.calls(['push']).isEmpty()

        where:
        ending | exists | second | termination | said
        'presence interrupted' | ended(Termination.INTERRUPTED) | null | Termination.INTERRUPTED | REGISTER
        'presence timed out' | ended(Termination.TIMED_OUT) | null | Termination.TIMED_OUT | REGISTER
        'presence refused' | GitCommandResult.of(1, '', 'error: store broken') | null | Termination.EXITED | 'store broken'
        'second reading interrupted' | GitCommandResult.of(0, '', '') | ended(Termination.INTERRUPTED) | Termination.INTERRUPTED | 'INTERRUPTED'
        'second reading without it' | GitCommandResult.of(0, '', '') | GitCommandResult.of(0, "${TIP} refs/heads/${BRANCH}\n", '') | Termination.EXITED | 'was not printed'
    }

    // A push point reads a failure from the result and catches nothing, so a pair that could not be
    //     read must arrive as a result too.
    def "FR4: a clone without the branch sends nothing and reports a failed push that names the branch"() {
        given:
        gitOutput(clone, 'checkout', '-q', '--detach')
        gitOutput(clone, 'update-ref', '-d', "refs/heads/${BRANCH}")

        when:
        def result = new ClosingPush(runner).push(clone, TASK)

        then:
        !result.succeeded()
        result.termination() == Termination.EXITED
        result.stderr().forLog().contains("could not read refs/heads/${BRANCH}: git ")

        and:
        gitOutput(origin, 'for-each-ref').isEmpty()
    }

    // The fences read the termination first: an interrupted or timed-out read says nothing about
    //     origin, and must not look like a push that origin refused.
    def "FR4: a pair that could not be read sends nothing and keeps how the read ended: #ending"() {
        given:
        def git = new ScriptedGit()
                .answer(['show-ref'], showRef)
                .answer(['push'], 0)

        when:
        def result = new ClosingPush(git).push(clone, TASK)

        then:
        !result.succeeded()
        result.termination() == termination
        result.stderr().forLog().contains(said)

        and:
        git.calls(['push']).isEmpty()

        where:
        ending | showRef | termination | said
        'interrupted' | ended(Termination.INTERRUPTED) | Termination.INTERRUPTED | 'git show-ref'
        'timed out' | ended(Termination.TIMED_OUT) | Termination.TIMED_OUT | 'git show-ref'
        'git could not answer' | GitCommandResult.of(128, '', 'fatal: broken') | Termination.EXITED | 'fatal: broken'
        'not whole at exit 0' | GitCommandResult.of(0, 'a1', '') | Termination.EXITED | 'git show-ref exited 0'
    }

    /** A read that did not run to its own exit, with an exit code of zero that must not be believed. */
    private static GitCommandResult ended(Termination termination) {
        GitCommandResult.of(0, '', '', termination)
    }
}
