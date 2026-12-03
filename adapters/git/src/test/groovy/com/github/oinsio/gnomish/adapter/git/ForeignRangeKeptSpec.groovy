package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.branch.BranchQuarantineException
import com.github.oinsio.gnomish.app.branch.ForeignRangeGate
import com.github.oinsio.gnomish.app.port.git.DivergenceOutcome
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR23 of harden-verification-integrity (design D28 rule 3), on a real bare origin: the replica
 * reconciler's retreat from a foreign range ({@link ForeignRangeRetreatSpec}) fires only for the
 * factory clone under a tenure, with origin's tip at or above the register and the pair a foreign
 * range. A host worktree, a claimless path, an origin below the register and a range above an open
 * round's register move nothing; in the host worktree the gate after the reconcile refuses the range.
 */
class ForeignRangeKeptSpec extends Specification implements ForeignRangeOriginFixture {

    @TempDir
    Path tempDir

    // Scenario: lifecycle/task-branch-contract / A host worktree keeps a range origin does not hold
    def "FR23: a host worktree under a tenure keeps a range above the parked register that origin does not hold"() {
        given: "the operator's own commit in A's task worktree, never pushed"
        def parked = pushedTask(true)
        commit(worktreeFor(TASK), 'local.txt', 'the operator, unpushed')
        def local = gitOutput(cloneDir, 'rev-parse', HEAD)
        def logs = LogCaptureSupport.attach(ReplicaPairReconciler)

        when:
        def outcome = ReplicaPairReconciler.forWorktree(runner, worktreeFor(TASK), TENURE).reconcile(TASK, BRANCH)

        then: 'the branch is not moved, and the pair is a foreign range for the gate to park'
        outcome == DivergenceOutcome.AHEAD
        gitOutput(cloneDir, 'rev-parse', HEAD) == local
        gitOutput(cloneDir, 'rev-parse', REGISTER) == parked
        discards(logs).isEmpty()
        shape(cloneDir) instanceof BranchShape.ForeignRange

        when: "the claimed pickup's gate reads the branch after this reconcile"
        ForeignRangeGate.afterReconcile(
                new GitTaskBranches(runner, TENURE, VirtualTimeGitRetries.gitInfrastructure()), cloneDir, TASK)

        then: 'it refuses the foreign range, which the quarantine arm parks, and neither ref moved'
        def refused = thrown(BranchQuarantineException)
        refused.shape() instanceof BranchShape.ForeignRange
        gitOutput(cloneDir, 'rev-parse', HEAD) == local
        gitOutput(cloneDir, 'rev-parse', REGISTER) == parked

        cleanup:
        logs?.detach()
    }

    def "FR23: a container clone keeps the range ahead of origin when #posture"() {
        given:
        def registered = pushedTask(parked)
        def ahead = operatorPush()
        def clone = containerClone(ahead, registered)
        originForcedTo(originAtParent ? "${registered}~1" : registered)
        def logs = LogCaptureSupport.attach(ReplicaPairReconciler)

        when:
        def outcome = ReplicaPairReconciler.forClone(runner, clone, epochs).reconcile(TASK, BRANCH)

        then: 'nothing moves'
        outcome == DivergenceOutcome.AHEAD
        gitOutput(clone, 'rev-parse', HEAD) == ahead
        gitOutput(clone, 'rev-parse', REGISTER) == registered
        discards(logs).isEmpty()

        cleanup:
        logs?.detach()

        where:
        posture | parked | originAtParent | epochs
        'the path is claimless' | true | false | ClaimEpochSource.NONE
        "origin's tip is below the register" | true | true | TENURE
        "the range is above an open round's register, not parked" | false | false | TENURE
    }
}
