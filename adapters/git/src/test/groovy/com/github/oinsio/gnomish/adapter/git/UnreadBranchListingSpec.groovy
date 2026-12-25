package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.git.BranchTipUnavailableException
import com.github.oinsio.gnomish.app.port.git.TaskListRow
import com.github.oinsio.gnomish.subprocess.Termination
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR13 of fix-torn-pair-read (design D12): which failed reads of one task branch become its row in
 * the task list, and which fail the list. The damaged clones are real, on the reftable backend.
 */
class UnreadBranchListingSpec extends Specification implements RefStoreDamageFixture, RegisteredBranchFixture {

    static final String TASK = 'T-1'
    static final String HEAD = TaskBranchRefs.head(TASK)
    static final String TRACKING = TaskBranchRefs.TRACKING_NAMESPACE + TASK
    static final String REGISTER = FactoryRegisterRefs.of(TASK).name()

    @TempDir
    Path tempDir

    def "FR13: #damage gives the branch an unread row, and the other branch keeps its own"() {
        given:
        def repo = twoTaskClone()
        damaging.call(this, repo)

        when:
        def rows = new TaskBranchLister(new GitProcessRunner()).list(repo)

        then:
        rows.size() == 2
        rows.find { it instanceof TaskListRow.Read }.taskId() == 'OTHER'
        def unread = rows.find {
            it instanceof TaskListRow.Unread
        } as TaskListRow.Unread
        unread.branchName() == TASK
        unread.refusal().cutOff().isEmpty()
        unread.refusal().reason().contains(says)

        where:
        damage | says | damaging
        'a register that names a missing object' | "bad ref ${REGISTER}" | { spec, clone ->
            spec.loseCommitOf(clone, REGISTER)
        }
        'a local branch that names a missing object' | "bad ref ${HEAD}" | { spec, clone ->
            spec.loseCommitOf(clone, HEAD)
        }
        'a tracking branch that names a missing object' | "bad ref ${TRACKING}" | { spec, clone ->
            spec.gitOutput(clone, 'update-ref', '-d', HEAD)
            spec.loseCommitOf(clone, TRACKING)
        }
        'a register that is a symbolic ref to nothing' | 'the register exists and was not printed' | { spec, clone ->
            spec.gitOutput(clone, 'symbolic-ref', REGISTER, 'refs/heads/nowhere')
        }
    }

    // One pass over the store stops at the damaged block for every pair, and git says nothing about it.
    def "FR13: a damaged block before the registers makes every branch an unread row, with no words of git"() {
        given:
        def repo = twoTaskClone()
        damageRefBlockBefore(repo, REGISTER, 0)

        when:
        def rows = new TaskBranchLister(new GitProcessRunner()).list(repo)

        then:
        rows*.branchName() == ['OTHER', TASK]
        rows*.refusal()*.reason().every {
            it == 'git show-ref exited 1 without printing a full object id'
        }
    }

    // The register is one ref for both copies of a branch, so the tracking copy is no way round it.
    def "FR13: a local branch git refused to read is not replaced by its tracking copy"() {
        given:
        def repo = twoTaskClone()
        gitOutput(repo, 'update-ref', TRACKING, currentHead(repo))
        loseCommitOf(repo, HEAD)

        when:
        def rows = new TaskBranchLister(new GitProcessRunner()).list(repo)

        then:
        rows.findAll {
            it instanceof TaskListRow.Unread
        }*.branchName() == [TASK]
        rows.size() == 2
    }

    def "FR13: a read that was cut off fails the list, as a cut-off enumeration does: #termination"() {
        given:
        def git = listing().answer([ShownPair.COMMAND], GitCommandResult.of(143, '', '', termination))

        when:
        new TaskBranchLister(git).list(tempDir)

        then:
        def cutOff = thrown(BranchTipUnavailableException)
        cutOff.cutOff() == Optional.of(termination.name())

        where:
        termination << [
            Termination.INTERRUPTED,
            Termination.TIMED_OUT
        ]
    }

    def "FR13: git's words in an unread row hold no line break and no escape, and the refusal is one DEBUG line"() {
        given:
        def git = listing().answer([ShownPair.COMMAND], 128, '', 'fatal: bad ref\nforged \u001B[2Jrow\n')
        List<TaskListRow> rows = []

        when:
        def events = LogCaptureSupport.capture(TaskBranchLister, Level.DEBUG) {
            rows = new TaskBranchLister(git).list(tempDir)
        }

        then:
        rows.size() == 1
        def reason = (rows[0] as TaskListRow.Unread).refusal().reason()
        reason.contains('fatal: bad ref')
        reason.contains('forged')
        !reason.codePoints().anyMatch { Character.isISOControl(it) }

        and:
        events.size() == 1
        events[0].level == Level.DEBUG
        events[0].formattedMessage.contains(TASK)
        events[0].throwableProxy.className == BranchTipUnavailableException.name
    }

    /** A clone with two registered task branches, {@code T-1} and {@code OTHER}. */
    private Path twoTaskClone() {
        def repo = initTaskWorkingRepo(tempDir, TASK)
        assert gitOutput(repo, 'rev-parse', '--show-ref-format') == 'reftable'
        gitOutput(repo, 'checkout', '-q', '--detach')
        gitOutput(repo, 'update-ref', TaskBranchRefs.head('OTHER'), currentHead(repo))
        [TASK, 'OTHER'].each { registerTip(repo, it) }
        repo
    }

    /** A git whose enumeration answers with the one local branch. */
    private static ScriptedGit listing() {
        new ScriptedGit()
                .answer([
                    'for-each-ref',
                    '*',
                    'refs/heads/*'
                ], 0, HEAD + '\n')
                .answer(['for-each-ref'], 0)
    }
}
