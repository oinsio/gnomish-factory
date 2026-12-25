package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.PlumbingCommitFixture
import com.github.oinsio.gnomish.app.port.tracker.AbortRecord
import com.github.oinsio.gnomish.app.port.tracker.RecoveryCause
import com.github.oinsio.gnomish.app.take.TakeResult
import java.nio.file.Path

/**
 * FR15 of fix-torn-pair-read (design D13): a claimed take whose task branch origin carries and the
 * fetch cannot deliver, because a ref of no task names an object the clone does not hold. It ends as a
 * crash the abort accounting counts, with git's words, and the daemon's remote condition stays closed.
 */
class UndeliveredBranchAtTakeSpec extends UnreadableRefSpecBase implements PlumbingCommitFixture {

    private static final String TASK = 'PROJ-1'
    private static final String BRANCH = 'gnomish/PROJ-1'
    private static final String TRACKING = 'refs/remotes/origin/gnomish/PROJ-1'

    // Scenario: git/git-task-persistence / A damaged ref of the clone that fails the fetch is not an outage of origin
    // Scenario: tracker/tracker-take / A fetch that fails while origin carries the ref spends an attempt
    def "FR15: a take whose fetch a damaged ref of the clone fails ends as a crash and signals no outage of origin: #copy"() {
        given: 'origin carries the task branch, and the clone holds an earlier copy of it or none'
        def writer = seedClone(tempDir, tempDir.resolve('origin.git').toString(), tempDir.resolve('writer'))
        pushTaskBranch(writer, 'first.txt')
        if (earlierCopy) {
            assert fetchFromOrigin(cloneDir, "refs/heads/${BRANCH}:${TRACKING}").exitCode() == 0
        }
        pushTaskBranch(writer, 'second.txt')
        assert (gitExitCode(cloneDir, 'show-ref', '--exists', TRACKING) == 0) == earlierCopy

        and: 'a ref of no task names an object the clone does not hold'
        def slot = serveSlot()
        loseCommitOf(cloneDir, 'refs/heads/unrelated')

        and: 'origin answers'
        assert gitExitCode(cloneDir, 'ls-remote', '--exit-code', 'origin', "refs/heads/${BRANCH}") == 0

        when:
        def result = slot.claimAndWork(resumeOrder(pipeline(), TASK))

        then: "one attempt is counted, with git's words"
        1 * tracker.recordAbort(REF, { AbortRecord it ->
            it.category() == RecoveryCause.INSTANCE_CRASH
        })
        result instanceof TakeResult.Aborted
        (result as TakeResult.Aborted).cause().contains("origin carries ${BRANCH}")
        (result as TakeResult.Aborted).cause().contains('fatal: bad object refs/heads/unrelated')

        and: 'the claim is not released as an outage, and the feed goes on taking other tasks'
        0 * tracker.release(_)
        0 * tracker.park(*_)
        !conditions.remote().isOpen()

        and: 'no branch of the task is created in the clone'
        gitExitCode(cloneDir, 'show-ref', '--exists', "refs/heads/${BRANCH}") == 2

        where:
        copy | earlierCopy
        'an earlier tracking ref' | true
        'no tracking ref' | false
    }

    private void pushTaskBranch(Path writer, String file) {
        if (gitExitCode(writer, 'show-ref', '--exists', "refs/heads/${BRANCH}") != 0) {
            gitOutput(writer, 'checkout', '-q', '-b', BRANCH)
        }
        commit(writer, file, file)
        gitOutput(writer, 'push', '-q', 'origin', BRANCH)
    }
}
