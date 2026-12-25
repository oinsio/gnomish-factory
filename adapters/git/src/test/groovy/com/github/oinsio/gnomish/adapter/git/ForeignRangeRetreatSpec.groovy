package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.DivergenceOutcome
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR23 of harden-verification-integrity (design D28 rule 3), on a real bare origin: a factory clone
 * keeps a foreign range only while origin does. The container clone B adopted the operator's commit
 * {@code X} above the parked register {@code P}; the operator then removed {@code X} from origin.
 * B's reconcile under a tenure discards {@code X} to origin's tip with the discard's own event, and
 * a second pass moves nothing. What keeps a range in place is {@link ForeignRangeKeptSpec}.
 */
class ForeignRangeRetreatSpec extends Specification implements ForeignRangeOriginFixture {

    @TempDir
    Path tempDir

    // Scenario: lifecycle/task-branch-contract / A range removed at origin leaves the container clone
    def "FR23: a container clone under a tenure gives up a foreign range origin no longer holds"() {
        given: 'B adopted the operator range X above the parked P; the operator removed X at origin'
        def parked = pushedTask(true)
        def foreign = operatorPush()
        def clone = containerClone(foreign, parked)
        originForcedTo(parked)
        def logs = LogCaptureSupport.attach(ReplicaPairReconciler)

        when:
        def outcome = ReplicaPairReconciler.forClone(runner, clone, TENURE).reconcile(TASK, BRANCH)

        then: "the clone's branch stands at origin's tip, the register unmoved"
        outcome == DivergenceOutcome.AHEAD
        gitOutput(clone, 'rev-parse', HEAD) == parked
        gitOutput(clone, 'rev-parse', REGISTER) == parked

        and: 'one WARN names the tip it left, under the tenure'
        def warned = discards(logs)
        warned.size() == 1
        warned[0].contains("taskId=${TASK}") && warned[0].contains('epoch=')
        warned[0].contains("discardedTip=${foreign}") && warned[0].contains("adoptedOriginTip=${parked}")

        and: "the shape is the registered commit's"
        shape(clone) == new BranchShape.Run(new RunState.Parked())

        when: 'the resume-start push runs'
        new GitTaskBranches(runner, TENURE, VirtualTimeGitRetries.gitInfrastructure())
                .reconcileRemote(clone, TASK, 'resume-start')

        then: 'no push delivers the removed commit to origin'
        gitOutput(origin, 'rev-parse', HEAD) == parked

        cleanup:
        logs?.detach()
    }

    // FR23, crash-consistency item 8: the retreat is one compare-and-swap; a second pass over the
    //     pair it left reads it equal and moves nothing.
    def "FR23: a second reconcile after the retreat is a no-op"() {
        given:
        def parked = pushedTask(true)
        def clone = containerClone(operatorPush(), parked)
        originForcedTo(parked)
        ReplicaPairReconciler.forClone(runner, clone, TENURE).reconcile(TASK, BRANCH)
        def logs = LogCaptureSupport.attach(ReplicaPairReconciler)

        when:
        def outcome = ReplicaPairReconciler.forClone(runner, clone, TENURE).reconcile(TASK, BRANCH)

        then:
        outcome == DivergenceOutcome.EQUAL
        gitOutput(clone, 'rev-parse', HEAD) == parked
        gitOutput(clone, 'rev-parse', REGISTER) == parked
        discards(logs).isEmpty()

        cleanup:
        logs?.detach()
    }
}
