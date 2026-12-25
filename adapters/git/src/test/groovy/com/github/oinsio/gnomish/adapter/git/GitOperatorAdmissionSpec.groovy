package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.OperatorAdmission
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.RunState
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR22 of harden-verification-integrity (design D27), on a real bare origin: the operator's
 * admission closes a foreign range — commits pushed onto a parked task's branch — with one commit
 * the factory writes on the tip, with no tree edit and a trailer naming the range, the branch and
 * the register moved in one ref transaction and pushed as a pair; it refuses a task with no foreign
 * range and a range that breaks the gnome range rule, moving neither ref. Both media: a container
 * clone reconciled through its refs, and the host clone reconciled through its task worktree.
 *
 * <p>FR6 of fix-torn-pair-read (design D5): the answer names the commit the admission itself wrote.
 */
class GitOperatorAdmissionSpec extends Specification implements OperatorAdmissionFixture {

    @TempDir
    Path tempDir

    // Scenario: git/git-task-persistence / An admitted range passes the next resume
    def "FR22: an admitted range is closed by one factory commit on the tip, the pair pushed (#medium)"() {
        given: 'a parked task, and an operator commit pushed onto its branch at origin'
        def parked = pushedTask(true)
        def foreign = operatorPush()
        def clone = host ? reconciledHostClone() : reconciledContainerClone(parked)
        assert shape(clone) == new BranchShape.ForeignRange(parked, foreign)

        when:
        def result = admit(clone)

        then: "the factory's commit stands on the tip it found, its tree the tip's, its trailer the range"
        def admission = gitOutput(clone, 'rev-parse', HEAD)
        result == new OperatorAdmission.Admitted(parked, foreign, admission, new OperatorAdmission.Delivery.Delivered())
        gitOutput(clone, 'rev-list', '--parents', '-n', '1', admission) == "${admission} ${foreign}"
        gitOutput(clone, 'rev-parse', "${admission}^{tree}") == gitOutput(clone, 'rev-parse', "${foreign}^{tree}")
        subjectOf(clone, admission) == 'gnomish: task admitted'
        gitOutput(clone, 'log', '-1', '--format=%(trailers:key=Gnomish-Admitted-Range,valueonly)', admission) ==
                "${parked}..${foreign}"

        and: 'the branch and the register both name it, in the clone and at origin'
        gitOutput(clone, 'rev-parse', REGISTER) == admission
        gitOutput(origin, 'rev-parse', HEAD) == admission
        gitOutput(origin, 'rev-parse', REGISTER) == admission

        and: 'the record is the registered one, so the branch is the parked shape it had, and a resume proceeds'
        shape(clone) == new BranchShape.Run(new RunState.Parked())

        and: 'a host worktree checked out on the branch stays clean'
        !host || gitOutput(worktreeFor(TASK), 'status', '--porcelain').isEmpty()

        where:
        medium | host
        'container' | false
        'host' | true
    }

    // Scenario: git/git-task-persistence / A commit written above the admission does not change its line
    def "FR6: the admission names the commit it wrote, not one written above it since"() {
        given: "another instance writes onto the branch right after the admission's ref transaction"
        def parked = pushedTask(true)
        def foreign = operatorPush()
        def clone = reconciledContainerClone(parked)
        def written = null
        def later = null
        def overtaken = new ActsOnceLanded(runner, {
            gitOutput(clone, 'rev-parse', REGISTER) != parked
        }, {
            written = gitOutput(clone, 'rev-parse', HEAD)
            later = gitOutput(clone, 'commit-tree', "${written}^{tree}", '-p', written, '-m', 'a later commit')
            gitOutput(clone, 'update-ref', HEAD, later, written)
        })

        when:
        def result = admit(clone, overtaken)

        then: 'the later commit is the tip, and the answer names the admission commit under it'
        overtaken.hasActed()
        gitOutput(clone, 'rev-parse', HEAD) == later
        subjectOf(clone, written) == 'gnomish: task admitted'
        result == new OperatorAdmission.Admitted(parked, foreign, written, new OperatorAdmission.Delivery.Delivered())
    }

    // Scenario: git/git-task-persistence / A task with no foreign range takes no admission
    def "FR22: a task with no foreign range takes no admission: #found"() {
        given:
        def registered = pushedTask(parked)
        def clone = reconciledContainerClone(registered)
        def before = [
            gitOutput(clone, 'rev-parse', HEAD),
            gitOutput(clone, 'rev-parse', REGISTER)
        ]

        when:
        def result = admit(clone)

        then: 'neither ref moves, and the answer says which of the two it found'
        [
            gitOutput(clone, 'rev-parse', HEAD),
            gitOutput(clone, 'rev-parse', REGISTER)
        ] == before
        gitOutput(origin, 'rev-parse', HEAD) == before[0]
        expected.isInstance(result)
        result instanceof OperatorAdmission.NothingAbove
                ? result == new OperatorAdmission.NothingAbove(new BranchShape.Run(new RunState.Parked()), registered,
                new OperatorAdmission.Delivery.Delivered())
                : (result as OperatorAdmission.NotAwaiting).shape() == new BranchShape.Run(new RunState.InProgress())

        where:
        found | parked | expected
        'a parked task with nothing above' | true | OperatorAdmission.NothingAbove
        'a task whose round is open' | false | OperatorAdmission.NotAwaiting
    }

    // Scenario: git/git-task-persistence / A range that fails the judgement is refused
    def "FR22: a range holding #offence is refused, naming the commit, and nothing moves"() {
        given:
        def parked = pushedTask(true)
        def offending = offence == 'a merge commit'
                ? mergePush()
                : operatorCommitPush(path, 'x', subject)
        def clone = reconciledContainerClone(parked)
        def tip = gitOutput(clone, 'rev-parse', HEAD)

        when:
        def result = admit(clone)

        then:
        result instanceof OperatorAdmission.RangeRefused
        def refused = result as OperatorAdmission.RangeRefused
        refused.register() == parked
        refused.tip() == tip
        refused.refs() == new OperatorAdmission.PairRefs(HEAD, REGISTER)
        refused.violation().forLog().contains(offending)

        and: 'neither ref moved, in the clone or at origin'
        gitOutput(clone, 'rev-parse', HEAD) == tip
        gitOutput(clone, 'rev-parse', REGISTER) == parked
        gitOutput(origin, 'rev-parse', HEAD) == tip
        gitOutput(origin, 'rev-parse', REGISTER) == parked

        where:
        offence | path | subject
        'a merge commit' | null | null
        "a commit with a 'gnomish: ' subject" | 'x.txt' | 'gnomish: task resumed'
        'a change of .gnomish-task/ outside decisions/' | '.gnomish-task/task.json' | 'edit'
    }

    // FR22: the decisions subtree is permitted to any range (design D26), so an operator's decision
    //     file is admitted like any other edit.
    def "FR22: a range that adds a decision file under .gnomish-task/decisions/ is admitted"() {
        given:
        def parked = pushedTask(true)
        def foreign = operatorCommitPush('.gnomish-task/decisions/note.md', 'a note', 'add a decision note')
        def clone = reconciledContainerClone(parked)

        expect:
        admit(clone) instanceof OperatorAdmission.Admitted
        gitOutput(clone, 'rev-parse', "${HEAD}^") == foreign
    }

    // Scenario: git/git-task-persistence / An admission run twice lands once
    def "FR22: an admission run again after it landed writes no second commit (#when)"() {
        given: 'an admission whose push #when'
        def parked = pushedTask(true)
        def foreign = operatorPush()
        def clone = reconciledContainerClone(parked)
        def first = admit(clone, killedPush ? new PushRefused(runner) : runner)
        def admission = gitOutput(clone, 'rev-parse', HEAD)

        expect:
        first instanceof OperatorAdmission.Admitted
        killedPush == ((first as OperatorAdmission.Admitted).delivery() instanceof OperatorAdmission.Delivery.Undelivered)
        killedPush == (gitOutput(origin, 'rev-parse', HEAD) == foreign)

        when: 'the command runs again over the pair it left'
        def second = admit(clone)

        then: 'no second commit is written, and the pair is pushed if origin lacked it'
        second == new OperatorAdmission.NothingAbove(new BranchShape.Run(new RunState.Parked()), admission,
                new OperatorAdmission.Delivery.Delivered())
        gitOutput(clone, 'rev-parse', HEAD) == admission
        gitOutput(clone, 'rev-parse', "${HEAD}^") == foreign
        gitOutput(origin, 'rev-parse', HEAD) == admission
        gitOutput(origin, 'rev-parse', REGISTER) == admission

        where:
        when | killedPush
        'landed' | false
        'never ran, as a kill after the transaction leaves it' | true
    }


    // FR22: a clone with no origin has nothing to deliver to; the admission still lands.
    def "FR22: an admission in a clone with no origin lands and pushes nothing"() {
        given:
        def parked = pushedTask(true)
        def foreign = operatorPush()
        def clone = reconciledContainerClone(parked)
        FixtureGitConfig.removeRemote(clone, 'origin')

        when:
        def result = admit(clone)

        then:
        result instanceof OperatorAdmission.Admitted
        (result as OperatorAdmission.Admitted).delivery() == new OperatorAdmission.Delivery.NoOrigin()
        gitOutput(clone, 'rev-parse', "${HEAD}^") == foreign
        gitOutput(origin, 'rev-parse', HEAD) == foreign
    }
}
