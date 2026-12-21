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

    // All four shapes are non-clean, so each verdict is raised inside the repair boundary of
    // resumeExisting: the assertion below is also FR15's "a quarantine keeps its own
    // classification" — it is a decision about the branch, never a failed repair to be retried.
    // Scenario: git/git-task-persistence / Unknown version refuses resume
    // Scenario: tracker/tracker-take / Corrupt branch parks once, not per pickup
    // Scenario: tracker/tracker-take / Unsupported version is a shape, not a crash
    def "FR15: #description is quarantined, never resumed"() {
        when:
        route(shape)

        then:
        def ex = thrown(BranchQuarantineException)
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
    //     into the resume like Parked, and the gate's refusal after the reconcile leaves the repair
    //     boundary as the quarantine it is, never as a failed recovery.
    def "FR23: a ForeignRange is routed into the resume, and the gate's refusal stays a quarantine"() {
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
        def refused = thrown(BranchQuarantineException)
        refused.shape() == foreign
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

    // FR23 of harden-verification-integrity (design D28 rule 4): a boundary violation raised by the
    //     resume's lifecycle commit or its salvage is as deterministic as a shape, so it leaves the
    //     repair boundary as itself — for the quarantine arm — never as a failed recovery counted
    //     against the unified accounting.
    def "FR23: a boundary violation repairing a non-clean shape leaves the repair boundary unwrapped"() {
        given:
        def violation = SampleBoundaryViolation.mergeFromOrigin('PROJ-1', 'c' * 40)
        def mechanics = Stub(ResumeMechanics) {
            loadBranch(_, _) >> {
                throw violation
            }
        }
        def git = new TaskGit(Stub(TaskStoreGit), Stub(TaskBranchGit), Stub(TaskWorktreeGit), new ClaimEpochBook())

        when:
        new TakeDispositionResume(mechanics, new TakeDecisionResume(mechanics), git, VirtualTimeRetries.terminalWrite())
                .resumeExisting(takeOrder(heldByUs(), Stub(Tracker)), new BranchShape.Run(new RunState.Parked()))

        then:
        def refused = thrown(SampleBoundaryViolation)
        refused.is(violation)
    }

    // FR14 of harden-verification-integrity (design D17 as amended): the runtime-disk refusal is the
    //     run's operator precondition wherever a box is created, so a resume repairing a non-clean
    //     shape lets it leave as itself, for the precondition arm, never as a failed recovery.
    def "FR14: a runtime-disk refusal repairing a non-clean shape leaves the repair boundary unwrapped"() {
        given:
        def refusal = new RuntimeDiskRefusedException(new DiskHeadroom(1, 100, 1, 100, DiskThresholds.DEFAULTS))
        def mechanics = Stub(ResumeMechanics) {
            loadBranch(_, _) >> {
                throw refusal
            }
        }
        def git = new TaskGit(Stub(TaskStoreGit), Stub(TaskBranchGit), Stub(TaskWorktreeGit), new ClaimEpochBook())

        when:
        new TakeDispositionResume(mechanics, new TakeDecisionResume(mechanics), git, VirtualTimeRetries.terminalWrite())
                .resumeExisting(takeOrder(heldByUs(), Stub(Tracker)), new BranchShape.Run(new RunState.Parked()))

        then:
        def refused = thrown(RuntimeDiskRefusedException)
        refused.is(refusal)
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
        thrown(BranchQuarantineException)
    }
}
