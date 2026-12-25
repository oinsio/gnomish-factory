package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.branch.BranchQuarantineException
import com.github.oinsio.gnomish.app.branch.ForeignRangeGate
import com.github.oinsio.gnomish.app.lease.ClaimEpochBook
import com.github.oinsio.gnomish.app.port.git.BranchAdoption
import com.github.oinsio.gnomish.app.port.git.BranchLocation
import com.github.oinsio.gnomish.app.port.git.TaskBranchGit
import com.github.oinsio.gnomish.app.port.git.TaskGit
import com.github.oinsio.gnomish.app.port.git.TaskStoreGit
import com.github.oinsio.gnomish.app.port.git.TaskWorktreeGit
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.RunState
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import java.nio.file.Path
import spock.lang.Specification

/**
 * FR23 of harden-verification-integrity (design D28 rule 2): one gate owns the classification read
 * after a resume's reconcile with origin and refuses a foreign range — and nothing else — before
 * the resume-start push or any write. Its three callers are driven on port mocks, so the order of
 * the calls is what is asserted: the reconcile, then the gate, and nothing after it.
 */
class ForeignRangeGateSpec extends Specification implements RunChainFakes {

    static final BranchShape.ForeignRange FOREIGN = new BranchShape.ForeignRange('a' * 40, 'b' * 40)
    static final BranchAdoption.AlreadyLocal LOCAL = new BranchAdoption.AlreadyLocal('PROJ-1')
    static final Path WORKTREE = Path.of('/tmp/gnomish-worktrees/PROJ-1')

    TaskBranchGit branches = Mock(TaskBranchGit)
    TaskWorktreeGit worktrees = Mock(TaskWorktreeGit)
    TaskStoreGit store = Mock(TaskStoreGit)

    private TaskGit git() {
        new TaskGit(store, branches, worktrees, new ClaimEpochBook())
    }

    // FR23: the gate's one refusal is a foreign range, carried whole to the quarantine arm.
    def "FR23: the gate refuses a ForeignRange with the shape it read"() {
        given:
        branches.classifyShape(CLONE_DIR, 'PROJ-1') >> FOREIGN

        when:
        ForeignRangeGate.afterReconcile(branches, CLONE_DIR, 'PROJ-1')

        then:
        def refused = thrown(BranchQuarantineException)
        refused.shape() == FOREIGN
        refused.message.contains('`gnomish admit <task>`')
    }

    // FR23: every other shape is already owned by the route that brought the resume here.
    def "FR23: the gate passes #shape through, as read"() {
        given:
        branches.classifyShape(CLONE_DIR, 'PROJ-1') >> shape

        expect:
        ForeignRangeGate.afterReconcile(branches, CLONE_DIR, 'PROJ-1') == shape

        where:
        shape << [
            new BranchShape.Run(new RunState.Parked()),
            new BranchShape.Run(new RunState.AwaitingApproval()),
            new BranchShape.Run(new RunState.Answered()),
            new BranchShape.Run(new RunState.InProgress()),
            new BranchShape.Delivered(),
            new BranchShape.Unknown('diverged')
        ]
    }

    // FR23 (D28 rule 2): the host bootstrap, behind take and run --resume alike.
    def "FR23: the host resume bootstrap refuses a foreign range after its reconcile, before the resume-start push"() {
        when:
        new TakeResumeBootstrap(git(), CLONE, 'taskId').bootstrap(CLONE_DIR, 'PROJ-1')

        then:
        1 * branches.locate(CLONE_DIR, 'PROJ-1') >> new BranchLocation.Local('refs/heads/gnomish/PROJ-1')
        1 * branches.adopt(CLONE_DIR, 'PROJ-1', _) >> LOCAL
        1 * worktrees.ensureWorktree(CLONE, LOCAL) >> WORKTREE

        then: 'the reconcile with origin first'
        1 * worktrees.reconcile(WORKTREE, 'PROJ-1', 'gnomish/PROJ-1')

        then: 'the classification of the pair it left'
        1 * branches.classifyShape(CLONE_DIR, 'PROJ-1') >> FOREIGN

        then: 'and nothing after it: no push, no read of the record'
        thrown(BranchQuarantineException)
        0 * branches.reconcileRemote(_, _, _)
        0 * store._
    }

    def "FR23: the container take bootstrap refuses a foreign range after its reconcile, before the resume-start push"() {
        given:
        def factoryCalls = 0
        def containers = new ContainerTakeSupport(null, { cloneDir, taskId, definition, creds ->
            factoryCalls++
            null
        } as ContainerSupportFactory)

        when:
        new TakeContainerResumeBootstrap(git(), containers, 'taskId').bootstrap(CLONE_DIR, 'PROJ-1', completingPipeline())

        then: 'the reconcile with origin first'
        1 * branches.ensureLocalTaskBranch(CLONE_DIR, 'PROJ-1') >> LOCAL

        then: 'the classification of the pair it left'
        1 * branches.classifyShape(CLONE_DIR, 'PROJ-1') >> FOREIGN

        then: 'and nothing after it'
        thrown(BranchQuarantineException)
        0 * branches.reconcileRemote(_, _, _)
        factoryCalls == 0
    }

    def "FR23: run --sandbox --resume refuses a foreign range after its reconcile, under exit code 9"() {
        given:
        def factoryCalls = 0
        def runner = new ContainerResumeRunner(assemblyRunning(new ScriptedExecutor([])), git(), 'taskId', { _c, _t, _def, _cred ->
            factoryCalls++
            null
        } as ContainerSupportFactory)

        when:
        runner.run(new RunOrder(CLONE_DIR, null, completingPipeline(), false), 'PROJ-1', null)

        then: 'the reconcile with origin first'
        1 * branches.ensureLocalTaskBranch(CLONE_DIR, 'PROJ-1') >> LOCAL

        then: 'the classification of the pair it left'
        1 * branches.classifyShape(CLONE_DIR, 'PROJ-1') >> FOREIGN

        then: 'and nothing after it: no push, no box, the command ends under its own code'
        def refused = thrown(BranchQuarantineException)
        0 * branches.reconcileRemote(_, _, _)
        factoryCalls == 0
        new RunExitCodeMapper().getExitCode(refused) == 9
    }

    // FR4 of fix-terminal-receipt-convergence: the gate's one read is also the read that names a
    // delivered tip, so the done report still writes nothing and opens no box.
    def "FR23: run --sandbox --resume names a delivered tip from the gate's own read"() {
        given:
        def factoryCalls = 0
        def runner = new ContainerResumeRunner(assemblyRunning(new ScriptedExecutor([])), git(), 'taskId', { _c, _t, _def, _cred ->
            factoryCalls++
            null
        } as ContainerSupportFactory)

        when:
        runner.run(new RunOrder(CLONE_DIR, null, completingPipeline(), false), 'PROJ-1', null)

        then:
        1 * branches.ensureLocalTaskBranch(CLONE_DIR, 'PROJ-1') >> LOCAL
        1 * branches.classifyShape(CLONE_DIR, 'PROJ-1') >> new BranchShape.Delivered()
        1 * branches.reconcileRemote(CLONE_DIR, 'PROJ-1', 'resume-start')
        1 * branches.readDelivered(CLONE_DIR, 'PROJ-1') >> {
            throw new IllegalStateException('stop at the report')
        }
        thrown(IllegalStateException)
        factoryCalls == 0
    }
}
