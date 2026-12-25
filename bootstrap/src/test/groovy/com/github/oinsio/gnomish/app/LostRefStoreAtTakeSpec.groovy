package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.git.TaskStart
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.tracker.AbortRecord
import com.github.oinsio.gnomish.app.port.tracker.RecoveryCause
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.gitobjects.RefTables

/**
 * FR12, FR14 of fix-torn-pair-read (design D11, "A store with no tables"): a claimed take of a task
 * whose branch the clone and origin both hold, in a clone whose ref store lost its list of tables. Git
 * calls every ref of that clone missing. The take must not start the task again: it ends as a crash
 * the abort accounting counts, and neither the clone nor origin gets a new branch.
 */
class LostRefStoreAtTakeSpec extends UnreadableRefSpecBase {

    private static final String TASK = 'PROJ-1'

    // Scenario: git/git-task-persistence / A ref store that cannot be opened hides no ref
    def "FR12: a take in a clone that lost its list of ref tables ends as a crash and starts no task again"() {
        given: 'a task with one closed round, held by the clone and by origin'
        repository().createTask(context(TASK), TaskStart.commit(cloneDir, 'HEAD'),
                new BasePin(resumableBaseRef(), BaseRefKind.BRANCH, BaseRule.DESIGNATOR), StartStates.at('build'))
        persistOneRound(TASK, StartStates.at('build'))
        gitOutput(cloneDir, 'push', '-q', 'origin',
                "refs/heads/gnomish/${TASK}:refs/heads/gnomish/${TASK}",
                "refs/gnomish-factory/${TASK}:refs/gnomish-factory/${TASK}")
        def atOrigin = gitOutput(cloneDir, 'ls-remote', 'origin')
        def slot = serveSlot()

        and:
        def store = cloneDir.resolve('.git/reftable').toFile()
        def tables = store.list().toList().toSet() - 'tables.list'
        RefTables.loseList(cloneDir.resolve('.git'))

        when:
        def result = slot.claimAndWork(resumeOrder(pipeline(), TASK))

        then: 'one attempt is counted, with the reason'
        1 * tracker.recordAbort(REF, { AbortRecord it ->
            it.category() == RecoveryCause.INSTANCE_CRASH
        })
        result instanceof TakeResult.Aborted
        (result as TakeResult.Aborted).cause().contains("refs/heads/gnomish/${TASK}: git show-ref exited 2")
        (result as TakeResult.Aborted).cause().contains('main-worktree/HEAD cannot be read either')

        and: 'the claim is not released as an outage, and the feed goes on taking other tasks'
        0 * tracker.release(_)
        0 * tracker.park(*_)
        !conditions.remote().isOpen()

        and: 'nothing was written: no table to the store of the clone, and no ref to origin'
        store.list().toList().toSet() == tables
        gitOutput(cloneDir, 'ls-remote', 'origin') == atOrigin
    }
}
