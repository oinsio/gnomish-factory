package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.tracker.AbortFacts
import com.github.oinsio.gnomish.app.port.tracker.AbortRecord
import com.github.oinsio.gnomish.app.port.tracker.RecoveryCause
import com.github.oinsio.gnomish.app.port.tracker.TaskSnapshot
import com.github.oinsio.gnomish.app.port.tracker.TrackerTask
import com.github.oinsio.gnomish.app.port.tracker.TrackerTaskState
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.gitobjects.RefTables
import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * FR14 of fix-torn-pair-read (design D11): a claimed take in a clone that cannot read a ref of its own,
 * while origin answers. The locate of the task branch and the refresh of the base both end as a crash
 * the abort accounting counts, and the daemon's remote condition, which would hold every other task,
 * stays closed.
 */
class UnreadableRefAtTakeSpec extends UnreadableRefSpecBase {

    private static final String TASK = 'PROJ-1'
    private static final String TAG = 'v1.18'
    private static final String TAG_REF = 'refs/tags/v1.18'

    // Scenario: git/git-task-persistence / An unreadable ref of the clone is not an outage of origin
    def "FR14: a take whose locate meets a ref store git cannot open ends as a crash and signals no outage of origin"() {
        given:
        def slot = serveSlot()
        RefTables.cutInHalf(cloneDir.resolve('.git'))

        and: 'origin answers'
        assert gitExitCode(cloneDir, 'ls-remote', '--exit-code', 'origin', 'HEAD') == 0

        when:
        def result = slot.claimAndWork(resumeOrder(pipeline(), TASK))

        then: 'one attempt is counted, with the reason git gave'
        1 * tracker.recordAbort(REF, { AbortRecord it ->
            it.category() == RecoveryCause.INSTANCE_CRASH
        })
        result instanceof TakeResult.Aborted
        (result as TakeResult.Aborted).cause().contains('refs/heads/gnomish/PROJ-1: git show-ref exited 1')
        (result as TakeResult.Aborted).cause().contains('failed to look up reference')

        and: 'the claim is not released as an outage, and the feed goes on taking other tasks'
        0 * tracker.release(_)
        0 * tracker.park(*_)
        !conditions.remote().isOpen()
    }

    // Scenario: git/git-task-persistence / An unreadable ref of the clone is not an outage of origin
    def "FR14: a #claim whose base tag the clone cannot read ends as a crash and signals no outage of origin"() {
        given: 'origin holds the tag, and the clone holds a tag of that name that does not resolve'
        gitOutput(cloneDir, 'tag', TAG)
        gitOutput(cloneDir, 'push', '-q', 'origin', TAG_REF)
        def order = made.call(this)
        gitOutput(cloneDir, 'symbolic-ref', TAG_REF, 'refs/heads/nowhere')

        when:
        def result = serveSlot().claimAndWork(order)

        then: 'one attempt is counted, with the reason git gave'
        1 * tracker.recordAbort(REF, { AbortRecord it ->
            it.category() == RecoveryCause.INSTANCE_CRASH
        })
        result instanceof TakeResult.Aborted
        (result as TakeResult.Aborted).cause().contains("${TAG_REF}: git show-ref exited 128")
        (result as TakeResult.Aborted).cause().contains('the ref exists and does not resolve')

        and: 'the claim is not released as an outage, and the feed goes on taking other tasks'
        0 * tracker.release(_)
        0 * tracker.park(*_)
        !conditions.remote().isOpen()

        where:
        claim | made
        'fresh claim' | { it.freshOrder() }
        'resume' | { it.pinnedResumeOrder() }
    }

    private TakeOrder freshOrder() {
        def task = new TrackerTask(REF,
                new TaskSnapshot(TASK, UntrustedText.tracker('title'), UntrustedText.tracker('body')),
                new TrackerTaskState.Ready(), AbortFacts.none(), false)
        new TakeOrder(new RunOrder(cloneDir, TAG, pipeline(), false), task, tracker, INSTANCE)
    }

    private TakeOrder pinnedResumeOrder() {
        def pin = new BasePin(TAG, BaseRefKind.TAG, BaseRule.DESIGNATOR)
        repository().createTask(context(TASK), TaskStart.commit(cloneDir, 'HEAD'), pin, StartStates.at('build'))
        persistOneRound(TASK, StartStates.at('build'))
        resumeOrder(pipeline(), TASK)
    }
}
