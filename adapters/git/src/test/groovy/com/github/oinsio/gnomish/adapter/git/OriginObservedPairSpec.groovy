package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.git.BranchLocation
import com.github.oinsio.gnomish.app.port.git.BranchLocationUnavailableException
import com.github.oinsio.gnomish.app.port.git.DivergenceOutcome
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.domain.branch.ClaimEpoch
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR20 of harden-verification-integrity (design D24), on real git and a bare origin: a decision that
 * writes a task's branch or register from origin's state uses only what that touchpoint's own fetch
 * landed. A tracking ref another fetch moved decides nothing, a failed fetch moves and adopts
 * nothing, and origin's answer that it carries no register removes the clone's fetched copy.
 */
class OriginObservedPairSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'PROJ-1'
    static final String BRANCH = 'gnomish/PROJ-1'
    static final String HEAD = "refs/heads/${BRANCH}"
    static final String TRACKING = "refs/remotes/origin/${BRANCH}"
    static final String REGISTER = 'refs/gnomish-factory/PROJ-1'
    static final String REGISTER_COPY = 'refs/remotes/origin/gnomish-factory/PROJ-1'

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    def underTenure = { String taskId ->
        Optional.of(new ClaimEpoch(7L))
    } as ClaimEpochSource

    Path bare
    Path seed
    Path clone

    /** Origin carries the branch at one commit; the clone holds it locally, with no register. */
    def setup() {
        bare = initBareRepo(tempDir, 'origin.git')
        seed = initWorkingRepo(tempDir, 'seed')
        commit(seed, 'seed.txt', 'seed')
        FixtureGitConfig.addRemote(seed, 'origin', bare.toString())
        gitOutput(seed, 'push', 'origin', 'HEAD:refs/heads/main')
        gitOutput(seed, 'checkout', '-b', BRANCH)
        commit(seed, 'a.txt', 'first')
        gitOutput(seed, 'push', 'origin', BRANCH)
        clone = seedClone(tempDir, bare.toString(), tempDir.resolve('clone'))
        fetchFromOrigin(clone, "refs/heads/${BRANCH}:${TRACKING}")
        gitOutput(clone, 'update-ref', HEAD, TRACKING)
    }

    private String at(Path repo, String ref) {
        def read = runner.run(repo, 'rev-parse', '--verify', '--quiet', ref)
        read.exitCode() == 0 ? read.stdout().forParsing().trim() : null
    }

    private String advanceOrigin(String file) {
        commit(seed, file, file)
        gitOutput(seed, 'push', 'origin', BRANCH)
        at(seed, 'HEAD')
    }

    private DivergenceOutcome reconcile() {
        ReplicaPairReconciler.forClone(runner, clone, underTenure).reconcile(TASK, BRANCH)
    }

    // Scenario: git/git-task-persistence / A tracking ref another fetch moved decides nothing
    def "FR20: a tracking branch a plain fetch moved, with the reconcile's own fetch failing, moves neither ref"() {
        given: 'origin moved on with its register; an operator\'s plain fetch brought the branch alone'
        def first = at(clone, HEAD)
        gitOutput(clone, 'update-ref', REGISTER, first)
        def ahead = advanceOrigin('b.txt')
        gitOutput(seed, 'push', 'origin', "HEAD:${REGISTER}")
        fetchFromOrigin(clone, "refs/heads/${BRANCH}:${TRACKING}")
        assert at(clone, TRACKING) == ahead

        and: 'then origin cannot be reached by the reconcile'
        FixtureGitConfig.setRemoteUrl(clone, 'origin', tempDir.resolve('nowhere.git').toString())
        def logs = LogCaptureSupport.attach(ReplicaPairReconciler)

        when:
        def outcome = reconcile()

        then: 'nothing moved, and the run continues on the clone\'s pair'
        outcome == DivergenceOutcome.EQUAL
        at(clone, HEAD) == first
        at(clone, REGISTER) == first

        and: 'one line says origin was not observed, naming the task'
        def lines = logs.list.findAll {
            it.formattedMessage.startsWith(OperatorEvent.ORIGIN_NOT_OBSERVED.head())
        }
        lines.size() == 1
        lines[0].level == Level.WARN
        lines[0].formattedMessage.contains("taskId=${TASK}")

        cleanup:
        logs?.detach()
    }

    // Scenario: git/git-task-persistence / A failed fetch parks no task
    def "FR20: a tracking-only branch whose touchpoint fetch fails is neither adopted nor classified"() {
        given: 'the clone holds the branch only as a tracking ref, with no register — Unregistered on a local read'
        gitOutput(clone, 'update-ref', '-d', HEAD)
        FixtureGitConfig.setRemoteUrl(clone, 'origin', tempDir.resolve('nowhere.git').toString())
        def branches = new GitTaskBranches(runner, underTenure, VirtualTimeGitRetries.gitInfrastructure())

        when: 'the take classifies the branch it locates'
        branches.classifyShape(clone, TASK)

        then: 'refused as an unestablished location — the take returns its claim on it — and not Unregistered'
        thrown(BranchLocationUnavailableException)

        when: 'the container resume asks for a local branch'
        branches.ensureLocalTaskBranch(clone, TASK)

        then: 'no head is created'
        thrown(BranchLocationUnavailableException)
        at(clone, HEAD) == null
    }

    def "FR20: an observed origin with no local head is half a pair: nothing is created, and the relation says so"() {
        given:
        gitOutput(clone, 'update-ref', '-d', HEAD)

        when:
        def outcome = reconcile()

        then:
        outcome == DivergenceOutcome.NO_REMOTE_TRACKING_REF
        at(clone, HEAD) == null
        at(clone, REGISTER) == null
    }

    // Scenario: git/git-task-persistence / A register origin no longer carries leaves no copy behind
    def "FR20: origin answering that it carries no register removes the fetched copy, the clone's own unchanged"() {
        given: 'a reconcile fetched origin\'s register into its copy and the clone registered it'
        gitOutput(seed, 'push', 'origin', "HEAD:${REGISTER}")
        reconcile()
        def registered = at(clone, REGISTER)
        assert at(clone, REGISTER_COPY) == registered

        and: 'origin then loses its register'
        gitOutput(seed, 'push', 'origin', ":${REGISTER}")

        when:
        def outcome = reconcile()

        then:
        outcome == DivergenceOutcome.EQUAL
        at(clone, REGISTER_COPY) == null
        at(clone, REGISTER) == registered
    }

    // Scenario: git/git-task-persistence / A clone register survives an origin that lost its own
    def "FR20: behind an origin that carries no register, the branch moves and the clone's register stays until the next push restores it"() {
        given: 'the clone registered the commit it holds; origin moved on and carries no register'
        def first = at(clone, HEAD)
        gitOutput(clone, 'update-ref', REGISTER, first)
        def ahead = advanceOrigin('b.txt')

        when:
        def outcome = reconcile()

        then:
        outcome == DivergenceOutcome.BEHIND
        at(clone, HEAD) == ahead
        at(clone, REGISTER) == first

        when: 'the next push of the pair'
        def push = new ClosingPush(runner).push(clone, TASK)

        then: 'origin\'s register is restored'
        push.exitCode() == 0
        at(bare, REGISTER) == first
    }
}
