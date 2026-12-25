package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.tracker.ClaimEpochSource
import com.github.oinsio.gnomish.gitobjects.RefTables
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.subprocess.Termination
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR12 of fix-torn-pair-read (design D11): what {@link WorktreeSalvage#discard} does with a working
 * copy whose {@code HEAD} names no commit, or could not be read. In every feature a ref called {@code
 * refs/tags/HEAD} names a commit with other content, which {@code git reset --hard HEAD} writes over
 * the working copy when the branch is gone. The repositories are real.
 */
class WorktreeDiscardHeadSpec extends Specification implements RefStoreDamageFixture {

    static final String BRANCH_REF = 'refs/heads/gnomish/PROJ-1'
    static final String NOT_RUN = OperatorEvent.WORKTREE_DISCARD_STEP_FAILED.head() +
    "discard step 'git reset --hard HEAD' was not run, and neither was 'git clean -fd'"

    @TempDir
    Path tempDir

    def runner = new GitProcessRunner()
    Path clone
    Path worktree
    String recorded

    def setup() {
        clone = initWorkingRepo(tempDir, 'clone')
        commit(clone, 'a.txt', 'recorded')
        recorded = currentHead(clone)
        worktree = addWorktree(clone, tempDir.resolve('linked'), 'gnomish/PROJ-1')
        commit(clone, 'a.txt', 'of the tag')
        gitOutput(clone, 'update-ref', 'refs/tags/HEAD', currentHead(clone))
        Files.writeString(worktree.resolve('a.txt'), 'half-done')
        Files.writeString(worktree.resolve('untracked.txt'), 'new file')
    }

    /** A linked worktree keeps {@code HEAD} in a ref table of its own, beside the clone's. */
    private void damageTheStore() {
        RefTables.cutInHalf(Path.of(gitOutput(worktree, 'rev-parse', '--absolute-git-dir')))
        cutRefTablesInHalf(clone)
    }

    private List discarding(GitRunner git = runner) {
        LogCaptureSupport.capture(WorktreeSalvage, Level.DEBUG) {
            new WorktreeSalvage(git, worktree, ClaimEpochSource.NONE).discard()
        }
    }

    private boolean leftAsItWas() {
        Files.readString(worktree.resolve('a.txt')) == 'half-done' &&
                Files.readString(worktree.resolve('untracked.txt')) == 'new file'
    }

    // Scenario: git/git-task-persistence / A tag named HEAD does not stand in for a missing checkout
    def "FR12: a working copy whose branch is gone is left as it was, and one line says that nothing was discarded"() {
        given:
        def index = gitOutput(worktree, 'ls-files', '--stage')
        gitOutput(clone, 'update-ref', '-d', BRANCH_REF)

        when:
        def lines = discarding()

        then:
        leftAsItWas()
        gitOutput(worktree, 'ls-files', '--stage') == index

        and:
        lines*.level == [Level.WARN]
        lines[0].formattedMessage.startsWith(NOT_RUN)
        lines[0].formattedMessage.contains('leftovers stay in the worktree')
        lines[0].formattedMessage.contains('no commit is checked out')
    }

    // On such a store `git reset` fails, and `git clean` runs and deletes the untracked files.
    def "FR12: a working copy whose HEAD git cannot read is left as it was, with git's reason"() {
        given:
        damageTheStore()

        when:
        def lines = discarding()

        then:
        leftAsItWas()
        lines*.level == [Level.WARN]
        lines[0].formattedMessage.startsWith(NOT_RUN)
        lines[0].formattedMessage.contains('HEAD: git symbolic-ref exited 128 ')
    }

    // Git takes such a store for an empty one and answers as for a detached HEAD.
    def "FR12: a working copy whose store lost the list of its tables is left as it was"() {
        given:
        RefTables.loseList(Path.of(gitOutput(worktree, 'rev-parse', '--absolute-git-dir')))

        when:
        def lines = discarding()

        then:
        leftAsItWas()
        lines*.level == [Level.WARN]
        lines[0].formattedMessage.startsWith(NOT_RUN)
        lines[0].formattedMessage.contains('HEAD: git show-ref exited 128 ')
    }

    def "FR12: a read of HEAD that was cut off discards nothing, and the line names how it ended"() {
        given:
        def git = new OneStepAnswers(runner, { List a ->
            a[0] == 'symbolic-ref'
        },
        GitCommandResult.of(0, BRANCH_REF + '\n', '', Termination.INTERRUPTED))

        when:
        def lines = discarding(git)

        then:
        leftAsItWas()
        lines*.level == [Level.WARN]
        lines[0].formattedMessage.startsWith(NOT_RUN)
        lines[0].formattedMessage.contains('INTERRUPTED')
    }

    def "FR12: a sound working copy, #kind, is discarded to its own commit beside a tag called HEAD"() {
        given:
        checkout.call(this)

        when:
        def lines = discarding()

        then:
        lines.empty
        Files.readString(worktree.resolve('a.txt')) == 'recorded'
        !Files.exists(worktree.resolve('untracked.txt'))
        gitOutput(clone, 'rev-parse', BRANCH_REF) == recorded

        where:
        kind | checkout
        'on its branch' | { s -> }
        'detached' | { s ->
            s.gitOutput(s.worktree, 'checkout', '-q', '--detach')
        }
    }
}
