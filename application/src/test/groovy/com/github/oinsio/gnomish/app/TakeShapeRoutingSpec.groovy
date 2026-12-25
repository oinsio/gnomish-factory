package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.branch.BranchQuarantineException
import com.github.oinsio.gnomish.app.branch.BranchRecoveryFailedException
import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.git.SampleBoundaryViolation
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.git.TaskWorktreeGit
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeRetries
import com.github.oinsio.gnomish.domain.engine.port.DiskHeadroom
import com.github.oinsio.gnomish.domain.engine.port.DiskThresholds
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskRefusedException
import spock.lang.Specification

/**
 * FR2, FR15 of harden-task-branch-contract: the resume table routes on the branch's classified
 * shape and nothing else, and the four shapes no automatic recovery can converge stop the run
 * with their own diagnosis rather than being resumed into a parse failure.
 */
class TakeShapeRoutingSpec extends Specification implements RunChainFakes {

    private void route(BranchShape shape) {
        def mechanics = Stub(ResumeMechanics)
        def git = new TaskGit(Stub(TaskStoreGit), Stub(TaskBranchGit), Stub(TaskWorktreeGit), new ClaimEpochBook())
        new TakeDispositionResume(mechanics, new TakeDecisionResume(mechanics), git, VirtualTimeRetries.terminalWrite())
                .resumeExisting(takeOrder(heldByUs(), Stub(Tracker)), shape)
    }

    // All four shapes are non-clean, so each verdict leaves the repair boundary of resumeExisting as
    // the failure a repair carries (design D10 of fix-torn-pair-read). That it still ends as the
    // quarantine it is, never as a failed repair to be retried, is RepairFailureOutcomeSpec's.
    // Scenario: git/git-task-persistence / Unknown version refuses resume
    // Scenario: tracker/tracker-take / Corrupt branch parks once, not per pickup
    // Scenario: tracker/tracker-take / Unsupported version is a shape, not a crash
    def "FR15: #description is quarantined, never resumed"() {
        when:
        route(shape)

        then:
        def repair = thrown(BranchRecoveryFailedException)
        repair.shape() == shape
        def ex = repair.failure() as BranchQuarantineException
        ex.message.contains('PROJ-1')
        ex.message.contains(fragment)

        where:
        description | shape | fragment
        'an unsupported state version' | new BranchShape.UnsupportedVersion('state.json', 9, 1) | 'state.json declaring version 9'
        'unreadable content' | new BranchShape.Corrupt('task.json: bad json') | 'corrupt content'
        'an unrecognized combination' | new BranchShape.Unknown('state without task') | 'unrecognized combination'
        // FR10 of fix-terminal-receipt-convergence (D13): still Unregistered after the locate's
        // touchpoint fetch, a branch has no register to roll forward from.
        'a branch without its register' | new BranchShape.Unregistered('refs/gnomish-factory/PROJ-1', 'b' * 40) | 'fetched without its factory register'
    }

    // FR23 of harden-verification-integrity (design D28 rule 2): the pickup's first read decides
    //     nothing for a foreign range — it is taken before the reconcile — so the shape is routed
    //     into the resume like Parked, and the gate's refusal after the reconcile is the
    //     quarantine the repair carries out.
    def "FR23: a ForeignRange is routed into the resume, which carries out the gate's refusal"() {
        given:
        def foreign = new BranchShape.ForeignRange('a' * 40, 'b' * 40)
        def mechanics = Mock(ResumeMechanics)
        def git = new TaskGit(Stub(TaskStoreGit), Stub(TaskBranchGit), Stub(TaskWorktreeGit), new ClaimEpochBook())

        when:
        new TakeDispositionResume(mechanics, new TakeDecisionResume(mechanics), git, VirtualTimeRetries.terminalWrite())
                .resumeExisting(takeOrder(heldByUs(), Stub(Tracker)), foreign)

        then: 'the resume loads the branch, whose bootstrap gate refuses the range'
        1 * mechanics.loadBranch(_, _) >> {
            throw new BranchQuarantineException('PROJ-1', foreign)
        }

        and:
        def repair = thrown(BranchRecoveryFailedException)
        (repair.failure() as BranchQuarantineException).shape() == foreign
    }

    // FR14 of harden-task-branch-contract: a failure while repairing a non-clean shape is named as
    // a failed recovery here — the one place that knows a repair was underway — so the crash
    // boundary can spend the right category of the unified accounting.
    def "FR14: a failure repairing a non-clean shape is named a failed recovery"() {
        given: 'loading the branch of a parked tip fails'
        def mechanics = Stub(ResumeMechanics) {
            loadBranch(_, _) >> {
                throw new IllegalStateException('fetch exploded')
            }
        }
        def git = new TaskGit(Stub(TaskStoreGit), Stub(TaskBranchGit), Stub(TaskWorktreeGit), new ClaimEpochBook())

        when:
        new TakeDispositionResume(mechanics, new TakeDecisionResume(mechanics), git, VirtualTimeRetries.terminalWrite())
                .resumeExisting(takeOrder(heldByUs(), Stub(Tracker)), new BranchShape.Run(new RunState.Parked()))

        then:
        def failed = thrown(BranchRecoveryFailedException)
        failed.shape() == new BranchShape.Run(new RunState.Parked())
        failed.cause.message == 'fetch exploded'
        failed.message.contains('PROJ-1')
    }

    // FR11 of fix-torn-pair-read (design D10): the boundary keeps no list of the failures that have an
    //     outcome of their own. It wraps them like any other, unchanged inside, and the dispatcher
    //     classifies what the wrapper carries.
    def "FR11: a #description repairing a non-clean shape is carried by the wrapper, unchanged"() {
        when:
        routeParkedFailingWith(failure)

        then:
        def repair = thrown(BranchRecoveryFailedException)
        repair.failure().is(failure)
        repair.cause.is(failure)

        where:
        description | failure
        'usage refusal' | new UsageException('no image')
        'boundary violation' | SampleBoundaryViolation.mergeFromOrigin('PROJ-1', 'c' * 40)
        'runtime-disk refusal' | new RuntimeDiskRefusedException(new DiskHeadroom(1, 100, 1, 100, DiskThresholds.DEFAULTS))
    }

    // FR11 of fix-torn-pair-read: a repair is named once, by the shape it was met on.
    def "FR11: a failure already named a failed recovery is not wrapped again"() {
        given:
        def named = new BranchRecoveryFailedException(
                'PROJ-1', new BranchShape.Run(new RunState.Aborted()), new IllegalStateException('inner'))

        when:
        routeParkedFailingWith(named)

        then:
        def failed = thrown(BranchRecoveryFailedException)
        failed.is(named)
    }

    /** Resumes a parked branch whose load dies of {@code failure}. */
    private void routeParkedFailingWith(RuntimeException failure) {
        def mechanics = Stub(ResumeMechanics) {
            loadBranch(_, _) >> {
                throw failure
            }
        }
        def git = new TaskGit(Stub(TaskStoreGit), Stub(TaskBranchGit), Stub(TaskWorktreeGit), new ClaimEpochBook())
        new TakeDispositionResume(mechanics, new TakeDecisionResume(mechanics), git, VirtualTimeRetries.terminalWrite())
                .resumeExisting(takeOrder(heldByUs(), Stub(Tracker)), new BranchShape.Run(new RunState.Parked()))
    }

    // FR11 of make-checkpoint-gate-durable: a gate loads the branch like any resumable shape — the
    // loaded routes decide approve-and-continue versus re-delivering a lost park (task 4.2) — and,
    // being clean, a failure there is not renamed a failed recovery.
    def "an AwaitingApproval shape loads the branch through the loaded routes"() {
        given:
        def mechanics = Mock(ResumeMechanics)
        def git = new TaskGit(Stub(TaskStoreGit), Stub(TaskBranchGit), Stub(TaskWorktreeGit), new ClaimEpochBook())

        when:
        new TakeDispositionResume(mechanics, new TakeDecisionResume(mechanics), git, VirtualTimeRetries.terminalWrite())
                .resumeExisting(takeOrder(heldByUs(), Stub(Tracker)), new BranchShape.Run(new RunState.AwaitingApproval()))

        then:
        1 * mechanics.loadBranch(_, 'PROJ-1') >> {
            throw new IllegalStateException('loaded')
        }
        def loaded = thrown(IllegalStateException)
        loaded.message == 'loaded'
    }

    // Bare is the fresh-claim route's shape and is decided before resume is ever reached, so
    // arriving here with it is a routing defect — the table says so instead of failing later on a
    // branch with nothing on it.
    def "FR2: a Bare shape never reaches the resume table"() {
        when:
        route(new BranchShape.Bare())

        then:
        def repair = thrown(BranchRecoveryFailedException)
        repair.failure() instanceof BranchQuarantineException
    }
}
