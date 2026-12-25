package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.git.BaseRefreshOutcome
import com.github.oinsio.gnomish.app.port.git.BaseRemedy
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualSleeper
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR12 of fix-torn-pair-read (design D11): {@code HEAD} names what a clone has checked out and never a
 * branch or a tag, so a base of that name is refused before origin is asked. Without the refusal,
 * whoever can push a ref called {@code HEAD} chooses the base, and the fetch of a branch of that name
 * writes through the symbolic ref {@code refs/remotes/origin/HEAD} and moves the tracking ref of the
 * default branch.
 */
class BaseRefreshCheckoutNameSpec extends Specification implements BareGitRepoFixture {

    private static final String DEFAULT_TRACKING = 'refs/remotes/origin/main'

    @TempDir
    Path tempDir

    private final VirtualSleeper sleeper = new VirtualSleeper(new VirtualClock())

    private Path origin
    private Path work
    private Path clone

    def setup() {
        (work, origin, clone) = initBaseRefTopology(tempDir)
        gitOutput(clone, 'symbolic-ref', 'refs/remotes/origin/HEAD', DEFAULT_TRACKING)
        gitOutput(work, 'checkout', 'main')
        commit(work, 'c.txt', 'three')
        assert gitExitCode(work, 'push', 'origin', 'main') == 0
    }

    // Scenario: git/git-task-persistence / The word HEAD is no base on origin
    def "FR12: a base HEAD of kind #kind is refused and nothing is fetched, when origin holds #planted"() {
        given: 'origin holds a ref of that name, and its default branch has moved past the clone'
        gitOutput(origin, 'update-ref', planted, 'refs/heads/develop')
        def refsBefore = refs()
        def trackingBefore = gitOutput(clone, 'rev-parse', DEFAULT_TRACKING)
        assert trackingBefore != gitOutput(origin, 'rev-parse', 'refs/heads/main')
        Path log = tempDir.resolve('head-base.log')

        when:
        def outcome = refresh(new GitProcessRunner(recordingGit(log).toString())).refresh(clone, 'HEAD', kind)

        then: 'the tracking ref of the default branch, and every other ref of the clone, stand where they stood'
        gitOutput(clone, 'rev-parse', DEFAULT_TRACKING) == trackingBefore
        refs() == refsBefore
        !Files.exists(clone.resolve('.git/FETCH_HEAD'))

        and: 'the refusal names the base, and only another base helps'
        outcome instanceof BaseRefreshOutcome.Refused
        def report = (outcome as BaseRefreshOutcome.Refused).refusal().reason()
        report.contains("The base 'HEAD'")
        report.contains('names the checkout of a clone')
        (outcome as BaseRefreshOutcome.Refused).refusal().remedy() == new BaseRemedy.Replace()

        and: 'no git command ran at all, so origin was not asked, and no retry was spent'
        recordedSubcommands(log) == []
        sleeper.slept.isEmpty()

        where:
        [kind, planted] << [
            [
                null,
                *BaseRefKind.values()
            ],
            [
                'refs/heads/HEAD',
                'refs/tags/HEAD'
            ]
        ].combinations()
    }

    private BaseRefresh refresh(GitProcessRunner runner) {
        new BaseRefresh(runner, new GitInfrastructureRetry(VirtualTimeEquipment.waitingOn(sleeper),
                GitInfrastructureRetry.DEFAULT_ATTEMPTS, GitInfrastructureRetry.DEFAULT_INITIAL_BACKOFF))
    }

    private String refs() {
        gitOutput(clone, 'for-each-ref', '--format=%(refname) %(objectname) %(symref)')
    }
}
