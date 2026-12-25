package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.GitOperatorAdmission
import com.github.oinsio.gnomish.adapter.git.PrintedGitCommands
import com.github.oinsio.gnomish.app.port.git.OperatorAdmission
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR10 of fix-torn-pair-read (design D9): the command a refused admission prints puts the task
 * branch and its register back on the registered commit together, and forces the branch alone.
 *
 * <p>The refusal comes from the real admission over a real clone, and every feature runs the
 * command it reads out of the line, on a real bare origin: that a lease named for one ref forces
 * no other ref is git's own behaviour, so git is asked. The task id holds characters a ref name
 * cannot, so a command built from the raw id is red.
 */
class AdmissionLineCommandSpec extends Specification implements BranchShapeFixture {

    private static final String TASK = 'acme/widgets#42'
    private static final String BRANCH = 'gnomish/acme-widgets-42'
    private static final String HEAD_REF = "refs/heads/${BRANCH}"
    private static final String REGISTER = 'refs/gnomish-factory/acme-widgets-42'

    @TempDir
    Path tempDir

    private Path origin
    private String earlier
    private String registered
    private String tip

    def setup() {
        setupSeededClone()
        origin = addConvergedOrigin(cloneDir, tempDir)
        branchOfShape('Parked', TASK)
        registered = gitOutput(cloneDir, 'rev-parse', REGISTER)
        earlier = gitOutput(cloneDir, 'rev-parse', "${REGISTER}^")
        tip = refusedRange()
        gitOutput(cloneDir, 'push', '-q', 'origin', "${tip}:${HEAD_REF}", "${registered}:${REGISTER}")
    }

    // Scenario: git/git-task-persistence / A refused admission names an atomic push of both refs
    def "FR10: the command of a refused admission puts both refs on the registered commit, origin's register #state"() {
        given:
        originRegisterAt(behind ? earlier : registered)

        when:
        def line = refusal()

        then: 'one atomic push of both refs in full, the lease named for the branch alone'
        PrintedGitCommands.of(line) == [
            "git push --atomic --force-with-lease=${BRANCH}:${tip} origin"
            + " ${registered}:${HEAD_REF} ${registered}:${REGISTER}"
        ]

        when: 'the operator runs it as the line prints it'
        def pushed = PrintedGitCommands.run(cloneDir, PrintedGitCommands.of(line).first())

        then: 'the range is gone from origin, and its register names the commit the branch went back to'
        pushed.succeeded()
        pairAtOrigin() == [registered, registered]

        where:
        state | behind
        "equal to the clone's" | false
        "behind the clone's" | true
    }

    // FR10, design D9: the lease is a force, and it is named for the branch only. A register that
    //     cannot move forward to the registered commit is refused, and the branch with it.
    def "FR10: the command does not force a register that is no ancestor of the clone's, #known"() {
        given: "origin's register names a commit beside the registered one, the branch still at the leased tip"
        def beside = commitAt(origin, earlier)
        originRegisterAt(beside)
        if (fetched) {
            assert seedFetch(cloneDir, origin.toString(), REGISTER + ':refs/beside').exitCode() == 0
        }

        when:
        def pushed = PrintedGitCommands.run(cloneDir, PrintedGitCommands.of(refusal()).first())

        then: 'git refuses the register by name, and neither ref moved'
        !pushed.succeeded()
        pushed.stderr().contains('[rejected]')
        pushed.stderr().contains(reason)
        pairAtOrigin() == [tip, beside]

        where:
        known | fetched | reason
        'the clone holding its commit' | true | '(non-fast-forward)'
        'the clone not holding its commit' | false | '(fetch first)'
    }

    // FR10, design D9: the lease protects a push that landed after the line was printed, and the
    //     register, which could move forward on its own here, stays with the branch.
    def "FR10: a branch that moved since the tip was read is refused by the lease, and neither ref moves"() {
        given:
        originRegisterAt(earlier)
        def line = refusal()
        def later = commitAt(origin, tip)
        gitOutput(origin, 'update-ref', HEAD_REF, later)

        when:
        def pushed = PrintedGitCommands.run(cloneDir, PrintedGitCommands.of(line).first())

        then:
        !pushed.succeeded()
        pushed.stderr().contains('(stale info)')
        pairAtOrigin() == [later, earlier]
    }

    /** An operator's commit above the register that the range rule refuses: a service subject. */
    private String refusedRange() {
        def worktree = worktreeFor(TASK)
        Files.writeString(worktree.resolve('operator.txt'), 'an edit the factory never wrote')
        commitAll(worktree, 'gnomish: task resumed')
        currentHead(worktree)
    }

    private String refusal() {
        def admission = new GitOperatorAdmission(runner, new VirtualClock()).admit(cloneDir, TASK)
        assert admission instanceof OperatorAdmission.RangeRefused
        AdmissionLine.of(TASK, admission)
    }

    private void originRegisterAt(String commit) {
        gitOutput(origin, 'update-ref', REGISTER, commit)
    }

    /** A new commit on {@code parent} in {@code repo}, which no ref names. */
    private String commitAt(Path repo, String parent) {
        gitOutput(repo, 'commit-tree', "${parent}^{tree}", '-p', parent, '-m', 'another writer')
    }

    private List<String> pairAtOrigin() {
        [HEAD_REF, REGISTER].collect { gitOutput(origin, 'rev-parse', it) }
    }
}
