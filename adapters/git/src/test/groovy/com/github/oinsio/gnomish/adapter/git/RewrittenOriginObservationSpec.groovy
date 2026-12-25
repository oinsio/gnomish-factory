package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.BranchAdoption
import com.github.oinsio.gnomish.app.port.git.BranchLocation
import com.github.oinsio.gnomish.app.port.git.DivergenceOutcome
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR20 of harden-verification-integrity (design D24 as amended 2026-12-03), on a real bare origin:
 * a clone whose remote-tracking ref holds a tip origin's branch no longer descends from observes
 * origin anyway, because the touchpoint fetch lands the branch whether or not it fast-forwards.
 * Before the amendment git rejected the update as a non-fast-forward, the atomic fetch landed
 * nothing, and both touchpoints answered "not observed" for as long as origin stayed rewritten: the
 * reconcile moved nothing, and the locate refused the stale copy on every pickup.
 *
 * <p>The locate is also the exit D28's second risk row gives the operator (task 4.2f, point f):
 * deleting the clone's local task branch, and nothing else, makes the next pickup take origin's line.
 */
class RewrittenOriginObservationSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'T-1'
    static final String BRANCH = 'gnomish/T-1'
    static final String HEAD = "refs/heads/${BRANCH}"
    static final String TRACKING = "refs/remotes/origin/${BRANCH}"
    static final String REGISTER = 'refs/gnomish-factory/T-1'

    static final ClaimEpochSource TENURE = { String taskId ->
        Optional.of(new ClaimEpoch(7L))
    } as ClaimEpochSource

    @TempDir
    Path tempDir

    GitProcessRunner runner = new GitProcessRunner()
    Path writer
    String registered
    String adopted
    String rewritten

    /**
     * Origin holds the branch at {@code adopted}, one commit above its register {@code registered};
     * the clone fetched it, its local branch at that tip and its register at {@code registered}.
     * Origin's branch is then rewritten to {@code rewritten}, a sibling of {@code adopted}.
     */
    private Path cloneLeftBehindByARewrite() {
        writer = initTaskWorkingRepo(tempDir, TASK)
        def origin = addConvergedOrigin(writer, tempDir)
        registered = currentHead(writer)
        commit(writer, 'adopted.txt', 'the line the clone holds')
        adopted = currentHead(writer)
        assert runner.run(writer, 'push', 'origin', "${adopted}:${HEAD}", "${registered}:${REGISTER}").exitCode() == 0

        Path clone = tempDir.resolve('clone')
        assert gitExitCode(tempDir, 'init', '-q', clone.toString()) == 0
        assertOnReftable(clone)
        FixtureGitConfig.addRemote(clone, 'origin', origin.toString())
        assert fetchFromOrigin(clone, "+${HEAD}:${TRACKING}").exitCode() == 0
        gitOutput(clone, 'update-ref', HEAD, adopted)
        gitOutput(clone, 'update-ref', REGISTER, registered)

        gitOutput(writer, 'reset', '-q', '--hard', registered)
        commit(writer, 'rewritten.txt', "origin's line after the rewrite")
        rewritten = currentHead(writer)
        assert runner.run(writer, 'push', '--force', 'origin', "${rewritten}:${HEAD}").exitCode() == 0
        assert gitExitCode(clone, 'merge-base', '--is-ancestor', gitOutput(clone, 'rev-parse', TRACKING), rewritten) != 0
        clone
    }

    private static List<String> lines(def logs, OperatorEvent event) {
        logs.list.findAll {
            it.formattedMessage.startsWith(event.head())
        }*.formattedMessage
    }

    // Scenario: git/git-task-persistence / A rewritten origin branch is observed
    def "FR20: the reconcile beside a local branch observes origin's rewritten tip and acts on it"() {
        given:
        def clone = cloneLeftBehindByARewrite()
        def logs = LogCaptureSupport.attach(ReplicaPairReconciler)

        when:
        def outcome = ReplicaPairReconciler.forClone(runner, clone, TENURE).reconcile(TASK, BRANCH)

        then: "origin's tip landed, and no line says origin was not observed"
        gitOutput(clone, 'rev-parse', TRACKING) == rewritten
        lines(logs, OperatorEvent.ORIGIN_NOT_OBSERVED).isEmpty()

        and: 'the pair is diverged, and the local line is discarded to origin\'s under the tenure'
        outcome == DivergenceOutcome.DIVERGED
        gitOutput(clone, 'rev-parse', HEAD) == rewritten
        gitOutput(clone, 'rev-parse', REGISTER) == registered
        def discarded = lines(logs, OperatorEvent.REPLICA_LOCAL_BRANCH_DISCARDED)
        discarded.size() == 1
        discarded[0].contains("discardedTip=${adopted}") && discarded[0].contains("adoptedOriginTip=${rewritten}")

        cleanup:
        logs?.detach()
    }

    // Scenario: git/git-task-persistence / A rewritten origin branch is observed
    def "FR20: with the local branch deleted and a stale tracking ref, the locate observes origin and the pickup adopts origin's line"() {
        given: "the operator deletes the clone's local task branch, and nothing else (task 4.2f, point f)"
        def clone = cloneLeftBehindByARewrite()
        gitOutput(clone, 'update-ref', '-d', HEAD)
        assert gitOutput(clone, 'rev-parse', TRACKING) == adopted
        def locator = new TaskBranchLocator(runner, VirtualTimeGitRetries.gitInfrastructure())

        when:
        def location = locator.locate(clone, TASK)

        then: "the locate answers origin's rewritten tip as observed"
        location == new BranchLocation.RemoteTracking(new BranchLocation.OriginRead.Observed(rewritten, Optional.of(registered)))
        gitOutput(clone, 'rev-parse', TRACKING) == rewritten
        gitOutput(clone, 'rev-parse', REGISTER) == registered

        when: 'the pickup adopts the location'
        def adoption = new TaskBranchAdoption(runner, locator).adopt(clone, TASK, location)

        then: "the clone's task branch is origin's line"
        adoption == new BranchAdoption.Adopted(TASK)
        gitOutput(clone, 'rev-parse', HEAD) == rewritten

        and: 'the next locate finds it local'
        locator.locate(clone, TASK) == new BranchLocation.Local(HEAD)
    }
}
