package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.agent.AgentProgressEvent
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.app.port.git.CurrentRound
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.gitobjects.RefTables
import com.github.oinsio.gnomish.logtext.RepeatSuppressor
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.subprocess.Termination
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR12 of fix-torn-pair-read (design D11): what each host reader of {@code HEAD} does when no commit
 * is checked out and when git could not say. In both a ref called {@code refs/tags/HEAD} names a
 * commit above the task's own, so a reader that took it would open a round on it, judge it, or push
 * for it. The repositories are real.
 */
class HeadReadersSpec extends Specification implements RefStoreDamageFixture {

    static final String TASK = 'PROJ-1'
    static final String BRANCH = 'gnomish/PROJ-1'
    static final String NO_CHECKOUT = 'no commit is checked out'
    static final AgentProgressEvent EVENT = new AgentProgressEvent.ToolStarted(UntrustedText.agent('Bash'))

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    Path clone
    Path worktree
    String opened

    def setup() {
        clone = initTaskWorkingRepo(tempDir, 'OTHER')
        worktree = addWorktree(clone, tempDir.resolve('linked'), BRANCH)
        opened = currentHead(worktree)
        gitOutput(clone, 'update-ref', 'refs/tags/HEAD', plumbCommit(clone, opened, 'tagged'))
    }

    private void deleteTheBranch() {
        gitOutput(clone, 'update-ref', '-d', 'refs/heads/' + BRANCH)
    }

    /** A linked worktree keeps {@code HEAD} in a ref table of its own, beside the clone's. */
    void damageTheStore() {
        def own = Path.of(gitOutput(worktree, 'rev-parse', '--absolute-git-dir'))
        RefTables.cutInHalf(own)
        cutRefTablesInHalf(clone)
    }

    // Scenario: git/git-task-persistence / A tag named HEAD does not stand in for a missing checkout
    def "FR12: no round opens on a worktree whose branch is gone"() {
        given:
        deleteTheBranch()
        def rounds = new CurrentRound()

        when:
        new RoundTokenMint(runner, rounds).openOnHead(worktree)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains('could not read HEAD: ')
        refused.message.contains(NO_CHECKOUT)

        when:
        rounds.opened()

        then:
        thrown(IllegalStateException)
    }

    def "FR12: no round opens on a worktree whose HEAD git cannot read"() {
        given:
        damageTheStore()

        when:
        new RoundTokenMint(runner, new CurrentRound()).openOnHead(worktree)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains('HEAD: git symbolic-ref exited 128 ')
    }

    // Git takes such a store for an empty one and answers as for a detached HEAD.
    def "FR12: no round opens, and no poll pushes, on a worktree whose store lost the list of its tables"() {
        given:
        def pushes = new RecordingPushes(runner)
        def listener = listener(pushes)
        RefTables.loseList(Path.of(gitOutput(worktree, 'rev-parse', '--absolute-git-dir')))

        when:
        new RoundTokenMint(runner, new CurrentRound()).openOnHead(worktree)

        then:
        def refused = thrown(BranchTipUnavailableException)
        refused.message.contains('HEAD: git show-ref exited 128 ')

        when:
        def lines = polled { listener.onProgress(EVENT) }

        then:
        lines*.level == [Level.WARN]
        lines[0].formattedMessage.contains('git show-ref exited 128 ')
        pushes.asked.empty
    }

    def "FR12: a round's boundary over a worktree whose branch is gone cannot be verified"() {
        given:
        deleteTheBranch()

        when:
        def verdict = new HostRoundBoundary(runner, worktree, TASK).committed(opened, new AttemptKey(TASK, 'implement', 0), RoundToken.of(opened))

        then: 'the commit of the tag is not judged as the round'
        verdict instanceof RangeVerdict.CannotVerify
        def evidence = (verdict as RangeVerdict.CannotVerify).evidence()
        evidence.contains('the boundary could not be verified')
        evidence.contains(NO_CHECKOUT)
    }

    def "FR12: a boundary whose read of HEAD #kind cannot be verified, and says so"() {
        given:
        def git = new OneStepAnswers(runner, { List a ->
            a == [
                'symbolic-ref',
                '--quiet',
                'HEAD'
            ]
        }, answer)

        when:
        def verdict = new HostRoundBoundary(git, worktree, TASK).committed(opened, new AttemptKey(TASK, 'implement', 0), RoundToken.of(opened))

        then:
        verdict instanceof RangeVerdict.CannotVerify
        (verdict as RangeVerdict.CannotVerify).evidence().contains(reason)

        where:
        kind | answer | reason
        'failed' | GitCommandResult.of(128, '', 'fatal: No such ref: HEAD') | 'No such ref: HEAD'
        'was cut off' | GitCommandResult.of(0, 'refs/heads/gnomish/PROJ-1\n', '', Termination.INTERRUPTED) | 'INTERRUPTED'
        'named no ref' | GitCommandResult.of(0, 'garbled\n', '') | 'git symbolic-ref exited 0 '
    }

    def "FR12: a poll over a worktree whose branch is gone observes no move and pushes nothing"() {
        given:
        def pushes = new RecordingPushes(runner)
        def listener = listener(pushes)
        deleteTheBranch()

        when:
        def lines = polled { 2.times { listener.onProgress(EVENT) } }

        then: 'one warning with the reason, then a repeat below the console'
        lines*.level == [Level.WARN, Level.DEBUG]
        lines[0].formattedMessage.startsWith(OperatorEvent.MID_ROUND_POLL_SKIPPED.head() + 'mid-round tip resolution skipped')
        lines[0].formattedMessage.contains(NO_CHECKOUT)
        pushes.asked.empty
    }

    def "FR12: a poll whose read of HEAD was cut off (#ended) is one warning that names it, and no push"() {
        given:
        def pushes = new RecordingPushes(new OneStepAnswers(runner, { List a ->
            a == [
                'symbolic-ref',
                '--quiet',
                'HEAD'
            ]
        }, GitCommandResult.of(0, 'refs/heads/gnomish/PROJ-1\n', '', ended)))
        def listener = listener(pushes)

        when:
        def lines = polled { listener.onProgress(EVENT) }

        then:
        lines*.level == [Level.WARN]
        lines[0].formattedMessage.contains(ended.name())
        pushes.asked.empty

        where:
        ended << [
            Termination.INTERRUPTED,
            Termination.TIMED_OUT
        ]
    }

    def "FR12: a poll over a store git cannot read is one warning with git's reason, and no push"() {
        given:
        def pushes = new RecordingPushes(runner)
        def listener = listener(pushes)
        damageTheStore()

        when:
        def lines = polled { listener.onProgress(EVENT) }

        then:
        lines*.level == [Level.WARN]
        lines[0].formattedMessage.contains('git symbolic-ref exited 128 ')
        lines[0].formattedMessage.contains('No such ref: HEAD')
        pushes.asked.empty
    }

    private MidRoundPushListener listener(GitRunner git) {
        new MidRoundPushListener(git, worktree, 'implement', 0, RoundToken.of(opened),
                new MidRoundPollContext(TASK, BRANCH, new RepeatSuppressor(new VirtualClock(Instant.EPOCH), Duration.ofMinutes(5))))
    }

    private static List polled(Closure poll) {
        def logs = LogCaptureSupport.attach(MidRoundPushListener, Level.DEBUG)
        try {
            poll.call()
            return logs.list.toList()
        } finally {
            logs.detach()
        }
    }

    /** Notes each question about origin, the first step of a push, and passes everything on. */
    private static final class RecordingPushes implements GitRunner {

        final List<String> asked = []
        private final GitRunner real

        RecordingPushes(GitRunner real) {
            this.real = real
        }

        @Override
        GitCommandResult run(Path cwd, String... args) {
            if (args[0] == 'remote') {
                asked << args.join(' ')
            }
            real.run(cwd, args)
        }

        @Override
        GitCommandResult run(Path cwd, com.github.oinsio.gnomish.gittransfer.GitTransfer transfer) {
            asked << transfer.argv().join(' ')
            real.run(cwd, transfer)
        }

        @Override
        GitCommandResult run(Path cwd, RefTransaction transaction) {
            real.run(cwd, transaction)
        }
    }
}
