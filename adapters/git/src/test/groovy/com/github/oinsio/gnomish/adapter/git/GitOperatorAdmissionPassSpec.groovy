package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.GitTaskRepositoryException
import com.github.oinsio.gnomish.app.port.git.OperatorAdmission
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.RunState
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR22 of harden-verification-integrity (design D27), on a real bare origin: the operator's
 * admission holds no claim, so its ref transaction is the one lock it shares with another writer of
 * the pair. A pass whose compare-and-swap lost reads the pair again and acts on it; three lost passes
 * are a second writer, and the command stops. The decision over the closed set of shapes is one
 * exhaustive step.
 */
class GitOperatorAdmissionPassSpec extends Specification implements OperatorAdmissionFixture {

    @TempDir
    Path tempDir

    // FR22 (design D27, across processes): the ref transaction is the one lock two writers share; an
    //     admission whose compare-and-swap lost to another writer reads the pair again and acts on it.
    def "FR22: an admission that lost the compare-and-swap to another admission reads again and lands nothing"() {
        given: 'a second admission lands while the first is judging the range'
        def parked = pushedTask(true)
        def foreign = operatorPush()
        def clone = reconciledContainerClone(parked)
        def racing = new OnRangeInspection(runner, 1, { admit(clone) })

        when:
        def result = admit(clone, racing)

        then: 'the loser found the parked shape the winner left, and one admission commit stands'
        def admission = gitOutput(clone, 'rev-parse', HEAD)
        result == new OperatorAdmission.NothingAbove(new BranchShape.Run(new RunState.Parked()), admission,
                new OperatorAdmission.Delivery.Delivered())
        gitOutput(clone, 'rev-parse', "${HEAD}^") == foreign
        gitOutput(clone, 'rev-parse', REGISTER) == admission
    }

    // FR22: the passes are bounded at three; a tip that keeps moving is a second writer, and the
    //     command stops rather than guess.
    def "FR22: a foreign range that moves under #moves passes is #outcome"() {
        given: 'another commit lands above the range while each of the first passes judges it'
        def parked = pushedTask(true)
        operatorPush()
        def clone = reconciledContainerClone(parked)
        def moving = new OnRangeInspection(runner, moves, {
            def tip = gitOutput(clone, 'rev-parse', HEAD)
            def next = gitOutput(clone, 'commit-tree', "${tip}^{tree}", '-p', tip, '-m', 'one more operator commit')
            gitOutput(clone, 'update-ref', HEAD, next, tip)
        })

        when:
        def result = null
        def failure = null
        try {
            result = admit(clone, moving)
        } catch (GitTaskRepositoryException e) {
            failure = e
        }

        then:
        (result instanceof OperatorAdmission.Admitted) == lands
        (failure != null) == !lands
        lands || failure.message.contains('moved under every one of 3 passes')

        where:
        moves | outcome | lands
        2 | 'admitted on the third' | true
        3 | 'refused after three' | false
    }

    // FR22: the one decision over the closed set — every shape, by name, and a readable run by its
    //     run state: an aborted run takes the step of a parked one (FR16 of model-task-run-aggregate,
    //     design D19).
    def "FR22: the admission's step for #shape.label() is #step"() {
        expect:
        GitOperatorAdmission.stepFor(shape) == step

        where:
        shape | step
        new BranchShape.ForeignRange('a' * 40, 'b' * 40) | GitOperatorAdmission.Step.ADMIT
        new BranchShape.Run(new RunState.Parked()) | GitOperatorAdmission.Step.NOTHING_ABOVE
        new BranchShape.Run(new RunState.Aborted()) | GitOperatorAdmission.Step.NOTHING_ABOVE
        new BranchShape.Run(new RunState.AwaitingApproval()) | GitOperatorAdmission.Step.NOTHING_ABOVE
        new BranchShape.Bare() | GitOperatorAdmission.Step.NOT_AWAITING
        new BranchShape.Run(new RunState.Created()) | GitOperatorAdmission.Step.NOT_AWAITING
        new BranchShape.Run(new RunState.InProgress()) | GitOperatorAdmission.Step.NOT_AWAITING
        new BranchShape.Run(new RunState.Answered()) | GitOperatorAdmission.Step.NOT_AWAITING
        new BranchShape.Run(new RunState.CompletedUncleaned()) | GitOperatorAdmission.Step.NOT_AWAITING
        new BranchShape.Delivered() | GitOperatorAdmission.Step.NOT_AWAITING
        new BranchShape.Unregistered('r', 't') | GitOperatorAdmission.Step.NOT_AWAITING
        new BranchShape.UnsupportedVersion('task.json', 9, 1) | GitOperatorAdmission.Step.NOT_AWAITING
        new BranchShape.Corrupt('x') | GitOperatorAdmission.Step.NOT_AWAITING
        new BranchShape.Unknown('x') | GitOperatorAdmission.Step.NOT_AWAITING
    }

    def "FR22: every shape of the closed set and every run state has a row above"() {
        expect: 'seven shapes besides the run, and the run in each of its seven states: fourteen rows'
        BranchShape.permittedSubclasses*.simpleName.toSet().size() == 8
        RunState.permittedSubclasses*.simpleName.toSet().size() == 7
    }
}
