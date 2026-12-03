package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.RegisteredCloneFixture
import com.github.oinsio.gnomish.app.port.TrackerWrite
import com.github.oinsio.gnomish.app.port.git.DivergenceOutcome
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.app.project.RegisteredClone
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR23 of harden-verification-integrity (design D28 rule 3), on a real bare origin: a factory clone
 * keeps a foreign range only while origin does. Instance A parks the task and pushes the pair; an
 * operator pushes a commit {@code X} onto the branch at origin; the container clone B adopted it,
 * its register still the parked commit {@code P}; the operator then removes {@code X} from origin.
 * B's reconcile under a tenure discards {@code X} to origin's tip with the discard's own event. A
 * host worktree, a claimless path, an origin below the register and a range above an open round's
 * register move nothing.
 */
class ForeignRangeRetreatSpec extends Specification implements BareGitRepoFixture, TaskSeedFixture {

    static final String TASK = 'PROJ-1'
    static final String BRANCH = 'gnomish/PROJ-1'
    static final String HEAD = "refs/heads/${BRANCH}"
    static final String REGISTER = 'refs/gnomish-factory/PROJ-1'

    @TempDir
    Path tempDir

    GitProcessRunner runner = new GitProcessRunner()
    Path cloneDir
    RegisteredClone registeredClone
    Path origin
    Path operator

    static final ClaimEpochSource TENURE = { String taskId ->
        Optional.of(new ClaimEpoch(7L))
    } as ClaimEpochSource

    /** Instance A's clone holds the task, parked (or still in a round), its pair pushed to origin. */
    private String pushedTask(boolean parked) {
        origin = initBareRepo(tempDir, 'origin.git')
        cloneDir = initWorkingRepo(tempDir, 'a')
        Files.writeString(cloneDir.resolve('init.txt'), 'init')
        commitAll(cloneDir, 'init')
        FixtureGitConfig.addRemote(cloneDir, 'origin', origin.toString())
        gitOutput(cloneDir, 'push', 'origin', 'HEAD:refs/heads/main')
        registeredClone = RegisteredCloneFixture.registered(tempDir.resolve('home'), cloneDir)
        seedTask(TASK)
        if (parked) {
            new GitTaskRepository(runner, registeredClone, ClaimEpochSource.NONE, new VirtualClock())
                    .recordOutcome(TASK, new TaskOutcome.Paused(TaskState.atStageStart('implement'), 'implement'), TrackerWrite.OWED)
            registerTip(cloneDir, TASK)
        }
        gitOutput(cloneDir, 'push', 'origin', HEAD, REGISTER)
        gitOutput(cloneDir, 'rev-parse', REGISTER)
    }

    /** The operator's commit pushed onto the branch at origin, from a clone of their own. */
    private String operatorPush() {
        operator = seedClone(tempDir, origin.toString(), tempDir.resolve('operator'))
        gitOutput(operator, 'checkout', '-q', '-b', 'task', "origin/${BRANCH}")
        commit(operator, 'operator.txt', 'an edit the factory never wrote')
        gitOutput(operator, 'push', '-q', 'origin', "HEAD:${HEAD}")
        gitOutput(operator, 'rev-parse', 'HEAD')
    }

    /** Container clone B, its branch at {@code tip} above the register {@code register}. */
    private Path containerClone(String tip, String register) {
        def clone = seedClone(tempDir, origin.toString(), tempDir.resolve('b'))
        gitOutput(clone, 'update-ref', HEAD, tip)
        gitOutput(clone, 'update-ref', REGISTER, register)
        clone
    }

    /** The operator removes the range at origin: the branch is forced back to {@code tip}. */
    private void originForcedTo(String tip) {
        gitOutput(operator, 'push', '-q', '--force', 'origin', "${tip}:${HEAD}")
    }

    private BranchShape shape(Path clone) {
        new GitTaskBranches(runner, ClaimEpochSource.NONE, VirtualTimeGitRetries.gitInfrastructure()).classifyShape(clone, TASK)
    }

    private static List<String> discards(def logs) {
        logs.list.findAll {
            it.formattedMessage.startsWith(OperatorEvent.REPLICA_LOCAL_BRANCH_DISCARDED.head())
        }*.formattedMessage
    }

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
        shape(clone) instanceof BranchShape.Parked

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
