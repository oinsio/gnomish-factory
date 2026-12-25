package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.fake.StartStates

/**
 * FR12 of fix-torn-pair-read (design D11): a resumed task whose pinned branch is gone from origin. A pin
 * is final, so the comment names only what works for a pinned task: restore the branch and return the
 * task, or close it and create a new task for the work. Real git, the real claim choke point and the git a serve slot is handed.
 */
class GonePinnedBranchSpec extends UnreadableRefSpecBase {

    private static final String TASK = 'PROJ-1'
    private static final String BASE = 'release/1.18'

    // Scenario: pipeline/pipeline-config / Resume after the pinned ref disappeared
    def "FR12: the comment on a pinned branch gone from origin advises what works for a pinned task, and restoring it does"() {
        given:
        String comment = null
        repository().createTask(context(TASK), TaskStart.commit(cloneDir, 'HEAD'),
                new BasePin(BASE, BaseRefKind.BRANCH, BaseRule.DESIGNATOR), StartStates.at('build'))
        persistOneRound(TASK, StartStates.at('build'))

        when:
        def parked = serveSlot().claimAndWork(resumeOrder(pipeline(), TASK))

        then:
        1 * tracker.park(REF, ParkReason.INFRA, _ as String) >> { TaskRef ref, ParkReason reason, String report ->
            comment = report
        }
        (parked as TakeResult.AwaitingHuman).reason() == ParkReason.INFRA

        and: 'both ways that work are named, and no other base is advised, because the pin is final'
        comment == """\
Task PROJ-1 is parked: the factory could not get the current commit of its pinned base.
Pinned ref: release/1.18
Detail:
Untrusted machine output:
~~~~
Origin holds no branch named 'release/1.18', which this task is pinned to.
~~~~
No stage attempt was spent and the claim was not released: the failure is deterministic, so re-claiming would only \
repeat it. Restore the branch 'release/1.18' on origin. Then return the task to work. If that is not possible, close \
this task and create a new task for the work: the factory does not start a task a second time."""

        when: 'the operator restores the branch and returns the task'
        gitOutput(tempDir.resolve('origin.git'), 'update-ref', "refs/heads/${BASE}", 'HEAD')
        def resumed = serveSlot().claimAndWork(resumeOrder(pipeline(), TASK))

        then:
        resumed instanceof TakeResult.Delivered
    }
}
