package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.agent.AgentProgressEvent
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.RoundToken
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.fake.RoundStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.gitobjects.RefTables
import com.github.oinsio.gnomish.logtext.RepeatSuppressor
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.subprocess.Termination
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR12 of fix-torn-pair-read (design D11): a {@code HEAD} git could not read is not a {@code HEAD} off
 * the task branch. The boundary of the round cannot be verified then, so the gnome is not blamed, and
 * the push is skipped with a line of its own. The repositories are real, and the damages are files
 * changed under the git dir of the task's worktree. A read that was cut off is scripted, because no
 * real repository can be asked for one.
 */
class HostHeadPositionSpec extends Specification implements RefStoreDamageFixture, RegisteredBranchFixture {

    static final String TASK = 'PROJ-1'
    static final String BRANCH = 'gnomish/PROJ-1'
    static final String NO_GIT_DIR = 'gitfile does not point to a valid repository'
    static final String NO_SUCH_REF = 'No such ref: HEAD'
    static final String NOT_VALID = "fatal: 'HEAD' - not a valid ref"
    static final String NAMED = 'refs/heads/gnomish/PROJ-1\n'
    static final List<String> ASK_NAME = [
        'symbolic-ref',
        '--quiet',
        'HEAD'
    ]
    static final List<String> CONFIRM = [
        'show-ref',
        '--verify',
        'HEAD'
    ]

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    Path clone
    Path worktree
    /** The git dir of the worktree itself, which holds its {@code HEAD} and a ref table of its own. */
    Path own
    String opened

    def setup() {
        clone = initTaskWorkingRepo(tempDir, 'OTHER')
        addRemote(clone, 'origin', initBareRepo(tempDir, 'origin.git').toString())
        worktree = addWorktree(clone, tempDir.resolve('linked'), BRANCH)
        own = Path.of(gitOutput(worktree, 'rev-parse', '--absolute-git-dir'))
        opened = currentHead(worktree)
        registerTip(worktree, TASK)
    }

    // Design D11: `git symbolic-ref --short` shortens a name only as far as it stays unambiguous, so
    //     beside a tag of the branch's name it prints heads/gnomish/PROJ-1.
    def "FR12: a worktree on its branch is on it, and its round sound, beside a tag of the branch's name"() {
        given:
        gitOutput(clone, 'update-ref', 'refs/tags/' + BRANCH, opened)
        assert gitOutput(worktree, 'symbolic-ref', '--short', 'HEAD') == 'heads/' + BRANCH

        expect:
        position() instanceof HeadPosition.OnBranch
        new HostRoundBoundary(runner, worktree, TASK).committed(opened, new AttemptKey(TASK, 'implement', 0), RoundToken.of(opened)) instanceof RangeVerdict.Clean
    }

    def "FR12: a worktree is off its branch, and its round a violation, when HEAD #kind"() {
        given:
        move.call(this)

        expect:
        position() instanceof HeadPosition.OffBranch

        and:
        def verdict = new HostRoundBoundary(runner, worktree, TASK).committed(opened, new AttemptKey(TASK, 'implement', 0), RoundToken.of(opened))
        verdict instanceof RangeVerdict.Violated
        (verdict as RangeVerdict.Violated).reason().contains('HEAD is not on the task branch "gnomish/PROJ-1"')

        where:
        kind | move
        'is detached at the very commit of the branch' | {
            it.gitOutput(it.worktree, 'checkout', '-q', '--detach')
        }
        'is detached at another commit' | {
            it.gitOutput(it.worktree, 'update-ref', '--no-deref', 'HEAD', it.plumbCommit(it.clone, it.opened, 'elsewhere'))
        }
        'names another branch' | {
            it.gitOutput(it.worktree, 'symbolic-ref', 'HEAD', 'refs/heads/other')
        }
        'names a ref outside refs/heads that ends in the branch\'s name' | {
            it.gitOutput(it.worktree, 'symbolic-ref', 'HEAD', 'refs/remotes/origin/' + BRANCH)
        }
    }

    def "FR12: the name of the task branch is no answer when the read #kind"() {
        when:
        def position = new HostBranchProbe(answering(answer), worktree, TASK).headPosition()

        then:
        position instanceof HeadPosition.Unread
        (position as HeadPosition.Unread).reason().forLog() == reason

        where:
        kind | answer | reason
        'failed after it printed the name' | GitCommandResult.of(128, NAMED, 'fatal: store broken') | 'git symbolic-ref exited 128 without printing a full object id: fatal: store broken'
        'was cut off by a stop' | GitCommandResult.of(0, NAMED, '', Termination.INTERRUPTED) | 'git symbolic-ref did not run to its own exit (INTERRUPTED)'
        'ran out of time' | GitCommandResult.of(0, NAMED, '', Termination.TIMED_OUT) | 'git symbolic-ref did not run to its own exit (TIMED_OUT)'
        'printed two names' | GitCommandResult.of(0, NAMED + NAMED, '') | 'git symbolic-ref exited 0 without printing a full object id'
    }

    // Scenario: git/git-task-persistence / A ref store that cannot be opened hides no ref
    def "FR12: a round's boundary cannot be verified, and the gnome is not blamed, when #kind"() {
        given:
        def boundary = new HostRoundBoundary(runner, worktree, TASK)
        damage.call(this)
        def asked = runner.run(worktree, 'symbolic-ref', '--quiet', 'HEAD')

        expect: 'git answered neither of the two exits that say where HEAD is'
        asked.exitCode() == 128

        and:
        def verdict = boundary.committed(opened, new AttemptKey(TASK, 'implement', 0), RoundToken.of(opened))
        verdict instanceof RangeVerdict.CannotVerify
        def evidence = (verdict as RangeVerdict.CannotVerify).evidence()
        evidence.contains('the boundary could not be verified in ' + worktree + ': could not read HEAD: git symbolic-ref exited 128 ')
        evidence.contains(said)

        where:
        kind | said | damage
        'the ref table of the worktree is cut in half' | NO_SUCH_REF | {
            RefTables.cutInHalf(it.own)
        }
        'the ref tables of the worktree and of the clone are cut in half' | NO_SUCH_REF | {
            RefTables.cutInHalf(it.own); it.cutRefTablesInHalf(it.clone)
        }
        'the file HEAD is gone' | NO_GIT_DIR | {
            Files.delete(it.own.resolve('HEAD'))
        }
        'the file HEAD is malformed' | NO_GIT_DIR | {
            it.own.resolve('HEAD').toFile().text = 'garbage\n'
        }
        'the git dir of the worktree is gone' | NO_GIT_DIR | {
            it.own.toFile().deleteDir()
        }
    }

    // Git takes such a store for an empty one, so it answers as for a detached HEAD, without a word.
    // Scenario: git/git-task-persistence / A ref store that cannot be opened hides no ref
    def "FR12: a store git takes for an empty one is no detached HEAD, and the gnome is not blamed, when #kind"() {
        given:
        damage.call(own)
        def asked = runner.run(worktree, 'symbolic-ref', '--quiet', 'HEAD')

        expect: 'the exit of a detached HEAD, with no text'
        asked.exitCode() == 1
        asked.stderr().forLog().empty

        and:
        def verdict = new HostRoundBoundary(runner, worktree, TASK).committed(opened, new AttemptKey(TASK, 'implement', 0), RoundToken.of(opened))
        verdict instanceof RangeVerdict.CannotVerify
        def evidence = (verdict as RangeVerdict.CannotVerify).evidence()
        evidence.contains('could not read HEAD: git show-ref exited 128 ')
        evidence.contains(NOT_VALID)

        and:
        position() instanceof HeadPosition.Unread

        where:
        kind | damage
        'the list of its tables is gone' | RefTables.&loseList
        'the list of its tables is empty' | RefTables.&emptyList
        'its directory is gone' | RefTables.&loseDirectory
    }

    // HEAD does hold an id here, and git shows none whose object the clone lacks. A branch whose commit
    //     is lost is unread by the same rule: the round has no commit that could be judged.
    def "FR12: a HEAD detached at a commit the clone does not hold is unread"() {
        given:
        def lost = plumbCommit(clone, opened, 'lost')
        gitOutput(worktree, 'update-ref', '--no-deref', 'HEAD', lost)
        Files.delete(clone.resolve('.git/objects').resolve(lost.take(2)).resolve(lost.drop(2)))

        expect:
        runner.run(worktree, 'symbolic-ref', '--quiet', 'HEAD').exitCode() == 1
        position() instanceof HeadPosition.Unread
        new HostRoundBoundary(runner, worktree, TASK).committed(opened, new AttemptKey(TASK, 'implement', 0), RoundToken.of(opened)) instanceof RangeVerdict.CannotVerify
    }

    def "FR12: a confirmation of a detached HEAD that was cut off (#ended) is unread, and names how it ended"() {
        given:
        def git = new OneStepAnswers(new OneStepAnswers(runner, { List a ->
            a[0] == 'show-ref'
        }, GitCommandResult.of(0, "${opened} HEAD\n", '', ended)), { List a ->
            a[0] == 'symbolic-ref'
        }, GitCommandResult.of(1, '', ''))

        when:
        def position = new HostBranchProbe(git, worktree, TASK).headPosition()

        then:
        position instanceof HeadPosition.Unread
        (position as HeadPosition.Unread).reason().forLog() == "git show-ref did not run to its own exit (${ended.name()})"

        where:
        ended << [
            Termination.INTERRUPTED,
            Termination.TIMED_OUT
        ]
    }

    // The probe runs before every push, so the confirmation may cost nothing where HEAD names a ref.
    def "FR12: where HEAD is takes #argvs.size() git process(es) when HEAD #kind"() {
        given:
        def git = new ScriptedGit()
        script.call(git)

        when:
        def position = new HostBranchProbe(git, worktree, TASK).headPosition()

        then:
        expected.isInstance(position)
        git.calls()*.argv == argvs

        where:
        kind | expected | argvs | script
        'names the task branch' | HeadPosition.OnBranch | [ASK_NAME] | { ScriptedGit g ->
            g.headNames('refs/heads/' + BRANCH)
        }
        'names another branch' | HeadPosition.OffBranch | [ASK_NAME] | { ScriptedGit g ->
            g.headNames('refs/heads/other')
        }
        'is detached' | HeadPosition.OffBranch | [ASK_NAME, CONFIRM] | { ScriptedGit g ->
            g.answer(ASK_NAME, 1).answer(CONFIRM, 0, 'a' * 40 + ' HEAD\n')
        }
    }

    // The close reads the pair before it looks at HEAD (design D7), and git reads no ref through a worktree
    //     whose own table is damaged, so the pair is what it names. A HEAD that alone cannot be read is a
    //     feature of VerifiedTipPersistenceSpec.
    def "FR12: the close of a round whose worktree store is damaged is a failed persist, and no violation"() {
        given:
        def persistence = HostRoundPersistence.over(runner, worktree, TASK, ClaimEpochSource.NONE)
        def key = new AttemptKey(TASK, 'implement', 0)
        RefTables.cutInHalf(own)

        when:
        persistence.persist(TASK, RoundStates.recorded(key), new ToolTrace(key, []))

        then:
        def refused = thrown(GitPersistFailedException)
        refused.message.contains('(git show-ref refs/heads/' + BRANCH + ')')
        refused.message.contains('git show-ref exited 1 ')
    }

    def "FR12: the push is skipped with a line that says HEAD could not be read, when the read #kind"() {
        given:
        def git = answer == null ? runner : answering(answer)
        damage.call(this)

        when:
        def lines = logged(BestEffortPush) {
            new BestEffortPush(git).pushBestEffort(TASK, 'implement', 2, worktree, BRANCH,
            new HostBranchProbe(git, worktree, TASK), new TipAdvance(opened, opened))
        }

        then:
        lines*.level == [Level.WARN]
        lines[0].formattedMessage.startsWith(OperatorEvent.PUSH_SKIPPED_HEAD_UNREAD.head())
        def line = lines[0].formattedMessage
        line.contains("push skipped: taskId=PROJ-1, stage=implement, round=2, branch=${BRANCH}, reason=HEAD could not be read: ")
        line.contains(said)
        !line.contains('not on the task branch')

        and: 'nothing reached origin'
        originHoldsNothing()

        where:
        kind | said | answer | damage
        'met a damaged store' | 'git symbolic-ref exited 128 ' | null | {
            RefTables.cutInHalf(it.own)
        }
        'met a store git takes for an empty one' | 'git show-ref exited 128 ' | null | {
            RefTables.loseList(it.own)
        }
        'was cut off by a stop' | 'INTERRUPTED' | GitCommandResult.of(0, NAMED, '', Termination.INTERRUPTED) | {
        }
        'ran out of time' | 'TIMED_OUT' | GitCommandResult.of(0, NAMED, '', Termination.TIMED_OUT) | {
        }
    }

    // The poll reads HEAD once for the tip, and the push it asks for reads it once more. HeadReadersSpec
    //     holds the first read; this is the second one.
    def "FR12: a poll that saw the tip move and then could not read HEAD pushes nothing, and says why once"() {
        given:
        def asked = 0
        def git = new OneStepAnswers(runner, { List a ->
            a[0] == 'symbolic-ref' && ++asked == 2
        }, GitCommandResult.of(128, '', 'fatal: No such ref: HEAD'))
        def listener = new MidRoundPushListener(git, worktree, 'implement', 0, RoundToken.of(opened),
                new MidRoundPollContext(TASK, BRANCH, new RepeatSuppressor(new VirtualClock(Instant.EPOCH), Duration.ofMinutes(5))))
        commit(worktree, 'gnome.txt', 'mid-round work')

        when:
        def lines = logged(BestEffortPush) {
            2.times {
                listener.onProgress(new AgentProgressEvent.ToolStarted(UntrustedText.agent('Bash')))
            }
        }

        then:
        lines*.level == [Level.WARN]
        lines[0].formattedMessage.startsWith(OperatorEvent.PUSH_SKIPPED_HEAD_UNREAD.head())
        originHoldsNothing()
    }

    private HeadPosition position() {
        new HostBranchProbe(runner, worktree, TASK).headPosition()
    }

    private boolean originHoldsNothing() {
        gitExitCode(clone, 'ls-remote', '--exit-code', 'origin') == 2
    }

    /** The real runner, but the question what {@code HEAD} names is answered with {@code answer}. */
    private GitRunner answering(GitCommandResult answer) {
        new OneStepAnswers(runner, { List a ->
            a[0] == 'symbolic-ref'
        }, answer)
    }

    private static List logged(Class<?> emitter, Closure<?> emit) {
        def logs = LogCaptureSupport.attach(emitter, Level.DEBUG)
        try {
            emit.call()
            return logs.list.toList()
        } finally {
            logs.detach()
        }
    }
}
