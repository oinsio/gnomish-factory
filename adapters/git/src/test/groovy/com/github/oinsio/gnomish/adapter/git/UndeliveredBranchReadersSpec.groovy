package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.git.BranchStateResult
import com.github.oinsio.gnomish.app.port.git.BranchUndeliveredException
import com.github.oinsio.gnomish.app.port.git.UsageHistoryResult
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR15 of fix-torn-pair-read (design D13), on real git and a live origin: a ref of the clone that names
 * an object the clone does not hold fails the fetch of a branch origin carries. A write path refuses
 * the branch with {@link BranchUndeliveredException}, and a display reader shows the clone's earlier
 * copy and says why, or refuses when there is none.
 */
class UndeliveredBranchReadersSpec extends Specification implements RegisteredRoundFixture, PlumbingCommitFixture {

    static final String BRANCH = 'gnomish/PROJ-1'
    static final String TRACKING = TaskBranchRefs.tracking('PROJ-1')
    static final String REGISTER = FactoryRegisterRefs.of('PROJ-1').name()

    /** Every reader of a location, over the branches port or the usage walk, on the clone it is given. */
    static final Map<String, Closure<?>> READERS = [
        shape: { Path clone -> overGit().classifyShape(clone, TASK) },
        adoption: { Path clone ->
            overGit().ensureLocalTaskBranch(clone, TASK)
        },
        delivered: { Path clone -> overGit().readDelivered(clone, TASK) },
        status: { Path clone -> overGit().readState(clone, TASK) },
        usage: { Path clone ->
            new UsageHistoryWalker(new GitProcessRunner(), VirtualTimeGitRetries.gitInfrastructure()).walk(clone, TASK)
        },
    ]

    @TempDir
    Path tempDir

    /** Another instance's clone, which holds nothing of the task until it fetches. */
    Path peer

    def setup() {
        setupRegisteredRound()
        def origin = initBareRepo(tempDir, 'origin.git')
        addRemote(cloneDir, 'origin', origin.toString())
        gitOutput(cloneDir, 'push', '-q', 'origin', 'HEAD:refs/heads/main', BRANCH, REGISTER)
        peer = seedClone(tempDir, origin.toString(), tempDir.resolve('peer'), '--branch', 'main', '--single-branch')
    }

    def "FR15: the #reader read refuses the branch with #copy, names git's reason and creates no head"() {
        given:
        if (held) {
            fetchEarlierCopy()
        }
        failEveryFetch()

        when:
        READERS[reader](peer)

        then:
        def undelivered = thrown(BranchUndeliveredException)
        undelivered.message.contains(TASK)
        undelivered.message.contains("origin carries ${BRANCH}")
        undelivered.message.contains('fatal: bad object refs/heads/unrelated')
        gitExitCode(peer, 'show-ref', '--exists', TIP_REF) == 2

        where:
        reader | held
        'shape' | true
        'shape' | false
        'adoption' | true
        'adoption' | false
        'delivered' | true
        'delivered' | false
        'status' | false
        'usage' | false

        copy = held ? 'an earlier copy in the clone' : 'no copy in the clone'
    }

    def "FR15: the #reader read shows the earlier copy as it was, and one line says why it was not refreshed"() {
        given:
        fetchEarlierCopy()
        def before = READERS[reader](peer)
        failEveryFetch()
        def logs = LogCaptureSupport.attach(UnrefreshedTrackingRead)

        when:
        def result = READERS[reader](peer)

        then: 'the state of the earlier copy, not of the branch origin holds now'
        shown.isInstance(result)
        result == before

        and:
        logs.list.size() == 1
        logs.list[0].level == Level.WARN
        def line = logs.list[0].formattedMessage
        line.startsWith(OperatorEvent.TRACKING_PAIR_NOT_REFRESHED.head())
        line.contains("taskId=${TASK}")
        line.contains(TRACKING)
        line.contains('fatal: bad object refs/heads/unrelated')

        cleanup:
        logs?.detach()

        where:
        reader | shown
        'status' | BranchStateResult.Found
        'usage' | UsageHistoryResult.Found
    }

    private static GitTaskBranches overGit() {
        new GitTaskBranches(new GitProcessRunner(), ClaimEpochSource.NONE, VirtualTimeGitRetries.gitInfrastructure())
    }

    /** What an earlier touchpoint of the peer left: the tracking ref and the register. */
    private void fetchEarlierCopy() {
        assert fetchFromOrigin(peer, "refs/heads/${BRANCH}:${TRACKING}").exitCode() == 0
        assert fetchFromOrigin(peer, "${REGISTER}:${REGISTER}").exitCode() == 0
    }

    /** Origin gets a commit the peer does not hold, and a ref of no task in the peer loses its object. */
    private void failEveryFetch() {
        def ahead = plumbCommit(cloneDir, "refs/heads/${BRANCH}", 'ahead')
        gitOutput(cloneDir, 'push', '-q', 'origin', "${ahead}:refs/heads/${BRANCH}")
        loseCommitOf(peer, 'refs/heads/unrelated')
        assert gitExitCode(peer, 'ls-remote', '--exit-code', 'origin', "refs/heads/${BRANCH}") == 0
    }
}
