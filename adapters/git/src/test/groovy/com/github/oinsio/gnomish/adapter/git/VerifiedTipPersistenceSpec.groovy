package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.git.TaskIdSanitizer
import com.github.oinsio.gnomish.app.port.agent.RoundClose
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.gitobjects.GitObjects
import java.nio.file.Files
import java.nio.file.Path
import java.util.Optional
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR13 of harden-logging-observability: a tip resolution recorded durably or gating a decision
 * refuses a blank result. Covers both attempt-persistence media (M6) — the sandboxed snapshot and
 * state commit, and the host worktree's round baseline — since a blank tip in either one outlives
 * the process it was written by.
 */
class VerifiedTipPersistenceSpec extends Specification implements BareGitRepoFixture, FailingSubcommandGitFixture {

    static final String TASK = 'PROJ-1'
    static final String BRANCH = TaskIdSanitizer.branchName(TASK)

    @TempDir
    Path tempDir

    Path cloneDir
    LocalBoxEnvironment box
    CurrentRound rounds = new CurrentRound()

    def setup() {
        cloneDir = initWorkingRepo(tempDir, 'factory-clone')
        new File(cloneDir.toFile(), 'seed.txt').text = 'seed'
        commitAll(cloneDir)
        gitOutput(cloneDir, 'branch', BRANCH)
        // The branch starts at a registered closing commit, as STARTED leaves it (design D13).
        gitOutput(cloneDir, 'update-ref', 'refs/gnomish-factory/' + BRANCH.substring('gnomish/'.length()), 'refs/heads/' + BRANCH)
        box = new LocalBoxEnvironment(cloneDir, Files.createDirectories(tempDir.resolve('box')))
        box.materialize(BRANCH, null)
    }

    /** A git that cannot read the {@code HEAD} of a worktree. */
    private GitRunner blindToHead() {
        new OneStepAnswers(new GitProcessRunner(), { List a ->
            a == [
                'symbolic-ref',
                '--quiet',
                'HEAD'
            ]
        }, GitCommandResult.of(128, '', GIT_FAILURE_STDERR))
    }

    /** A git that cannot read any ref by its name: the quarantine, the task's branch and its register. */
    private GitProcessRunner blindToRefs() {
        new GitProcessRunner(gitFailingOn(tempDir, 'show-ref').toString())
    }

    // Scenario: git/git-task-persistence / A blank tip is never recorded
    def "FR13: a snapshot whose tip cannot be resolved records no attempt commit"() {
        given:
        def snapshotStep = new EnvironmentRoundSnapshot(box, blindToRefs(), cloneDir, OpenedRound.reopen(rounds, cloneDir, BRANCH))
        new File(box.workingCopy.toFile(), 'work.txt').text = 'gnome work'

        when:
        snapshotStep.snapshot(TASK, 'implement', 1, RoundClose.VERIFIABLE)

        then: 'the step fails with the git evidence rather than recording the empty string'
        def failure = thrown(BranchTipUnavailableException)
        failure.message.contains(GIT_FAILURE_STDERR)

        and: 'no attempt commit was recorded at all'
        noAttemptCommitRecorded()
    }

    /** True when the open round was left without a snapshot — the cell's own "not closed" signal. */
    private boolean noAttemptCommitRecorded() {
        try {
            rounds.closed()
            return false
        } catch (IllegalStateException ignored) {
            return true
        }
    }

    // FR13 of make-checkpoint-gate-durable: the baseline is the round's token, so the one tip the
    //     sandboxed persist still resolves is the harvested state commit it judges
    def "FR13: the sandboxed persist refuses to judge a harvested tip it cannot resolve"() {
        given: 'a closed round, and a persistence whose git cannot resolve the tip after the harvest'
        def gitObjects = GitObjects.open(cloneDir.resolve('.git'), Files.createDirectories(tempDir.resolve('tmp')))
        def closed = OpenedRound.reopen(rounds, cloneDir, BRANCH)
        new EnvironmentRoundSnapshot(box, new GitProcessRunner(), cloneDir, closed).snapshot(TASK, 'implement', 1, RoundClose.VERIFIABLE)
        def persistence = new EnvironmentAttemptPersistence({
            -> Optional.of(box)
        }, blindToRefs(), cloneDir, gitObjects, rounds, ClaimEpochSource.NONE, new VirtualClock())

        when:
        persistence.persist(TASK, RoundStates.recorded(new ToolTrace(new AttemptKey(TASK, 'implement', 1), []).key()),
        new ToolTrace(new AttemptKey(TASK, 'implement', 1), []))

        then: 'the admission cannot judge the round on refs that do not resolve: infrastructure, carrying git\'s words'
        def failure = thrown(GitPersistFailedException)
        failure.message.contains('harvest admission')
        failure.message.contains(GIT_FAILURE_STDERR)
    }

    // The host round's baseline is minted at the round's open (MidRoundPushRoundsSpec, "a worktree
    // whose tip does not resolve fails the round's open"); its close reads HEAD again, and a read
    // that never answered is cannot-verify, never a clean boundary (design D22 of
    // migrate-verify-to-executor-contract: the base lives in the run's cell, not here).
    def "FR13: the host twin refuses to judge a round boundary whose HEAD does not resolve"() {
        given:
        def worktree = initWorkingRepo(tempDir, 'worktree')
        new File(worktree.toFile(), 'a.txt').text = 'first'
        commitAll(worktree)
        assert gitExitCode(worktree, 'checkout', '-q', '-b', BRANCH) == 0
        def cell = HostRoundPersistence.openedAtHead(new GitProcessRunner(), worktree)
        def key = new AttemptKey(TASK, 'implement', 0)

        when:
        new GitAttemptPersistence(blindToHead(), worktree, TASK, ClaimEpochSource.NONE, cell, new VirtualClock())
                .persist(TASK, RoundStates.recorded(key), new ToolTrace(key, []))

        then: 'infrastructure, carrying git\'s words'
        def failure = thrown(GitPersistFailedException)
        failure.message.contains('round boundary')
        failure.message.contains(GIT_FAILURE_STDERR)
    }
}
