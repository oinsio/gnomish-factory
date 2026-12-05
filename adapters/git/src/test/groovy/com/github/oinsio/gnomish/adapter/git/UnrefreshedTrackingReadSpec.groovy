package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.git.BranchLocationUnavailableException
import com.github.oinsio.gnomish.app.port.git.BranchStateResult
import com.github.oinsio.gnomish.app.port.git.UsageHistoryResult
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR20 of harden-verification-integrity (design D24), on real git and a bare origin: a task branch
 * the clone holds only as a tracking ref the touchpoint fetch could not refresh is shown by the
 * display readers ({@code status}, {@code usage}), which say the pair was not refreshed; the
 * delivery read, which decides a tracker write, refuses it as an unestablished location.
 */
class UnrefreshedTrackingReadSpec extends Specification implements BareGitRepoFixture {

    static final String TASK = 'PROJ-1'
    static final String BRANCH = 'gnomish/PROJ-1'

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    def retry = VirtualTimeGitRetries.gitInfrastructure()

    Path clone

    /** The clone holds the branch only as a tracking ref, and origin then cannot be reached. */
    def setup() {
        def bare = initBareRepo(tempDir, 'origin.git')
        def seed = initWorkingRepo(tempDir, 'seed')
        commit(seed, 'seed.txt', 'seed')
        FixtureGitConfig.addRemote(seed, 'origin', bare.toString())
        gitOutput(seed, 'push', 'origin', 'HEAD:refs/heads/main')
        gitOutput(seed, 'checkout', '-b', BRANCH)
        commit(seed, 'a.txt', 'first')
        gitOutput(seed, 'push', 'origin', BRANCH)
        clone = seedClone(tempDir, bare.toString(), tempDir.resolve('clone'))
        fetchFromOrigin(clone, "refs/heads/${BRANCH}:refs/remotes/origin/${BRANCH}")
        FixtureGitConfig.setRemoteUrl(clone, 'origin', tempDir.resolve('nowhere.git').toString())
    }

    def "FR20: the #reader read shows the tracking ref and says the pair was not refreshed"() {
        given:
        def logs = LogCaptureSupport.attach(UnrefreshedTrackingRead)

        when:
        def result = read(clone)

        then: 'the branch is shown'
        shown(result)

        and: 'one WARN names the task and the ref'
        def lines = logs.list.findAll {
            it.formattedMessage.startsWith(OperatorEvent.TRACKING_PAIR_NOT_REFRESHED.head())
        }
        lines.size() == 1
        lines[0].level == Level.WARN
        lines[0].formattedMessage.contains("taskId=${TASK}")
        lines[0].formattedMessage.contains("refs/remotes/origin/${BRANCH}")

        cleanup:
        logs?.detach()

        where:
        reader | read | shown
        'status' | { Path c ->
            new BranchStateReader(new GitProcessRunner(), VirtualTimeGitRetries.gitInfrastructure()).read(c, TASK)
        } | {
            it instanceof BranchStateResult.Shaped
        }
        'usage' | { Path c ->
            new UsageHistoryWalker(new GitProcessRunner(), VirtualTimeGitRetries.gitInfrastructure()).walk(c, TASK)
        } | {
            // Shown: located, whether or not this clone holds the register (FR24 of
            //     harden-verification-integrity names that case Unregistered).
            !(it instanceof UsageHistoryResult.NotFound)
        }
    }

    def "FR20: the delivery read, which decides a tracker write, refuses a tracking ref that was not refreshed"() {
        when:
        new DeliveredBranchReader(runner, retry).read(clone, TASK)

        then:
        thrown(BranchLocationUnavailableException)
    }
}
