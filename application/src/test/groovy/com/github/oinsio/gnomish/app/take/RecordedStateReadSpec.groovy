package com.github.oinsio.gnomish.app.take

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.adapter.git.SeededCloneFixture
import com.github.oinsio.gnomish.app.TaskGitFixture
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.StageVisit
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * {@link RecordedStateRead}: the failure arms' one read of a task's recorded state (design D14 of
 * fix-untruthful-operator-reports), on a real repository: the state at the task's registered commit,
 * read by the factory clone's path with no worktree left; none for a task with no register; none
 * and one coded WARN for a read that failed, never a throw. The container medium's read of the same
 * clone is {@code RecordedStateReadMediaSpec} in {@code :bootstrap}.
 *
 * <p>FR16 of fix-untruthful-operator-reports.
 */
class RecordedStateReadSpec extends Specification implements SeededCloneFixture {

    @TempDir
    Path tempDir

    private final RecordedStateRead read = new RecordedStateRead(TaskGitFixture.real().store())

    def setup() {
        setupSeededClone()
    }

    // FR16, D14: the read runs in the clone, whose ref store holds the register; the worktree the
    //     round was recorded in is gone, so nothing but the clone's .git can have answered
    def "FR16: the state at the register is read by the clone's path with no worktree"() {
        given: 'a task whose round recorded a state at a later stage, and whose worktree is removed'
        def written = new TaskState(new Position.AtStage('review'), StageVisit.first(), 2, [], UsageSnapshot.EMPTY, ExecutorVersions.none(), [], 0)
        persistRound('PROJ-1', written, 'review')
        gitOutput(cloneDir, 'worktree', 'remove', '--force', worktreeFor('PROJ-1').toString())
        assert !Files.exists(worktreeFor('PROJ-1'))

        when:
        def events = []
        TaskState state = null
        events = LogCaptureSupport.capture(RecordedStateRead, Level.WARN) {
            state = read.read(cloneDir, 'PROJ-1')
        }

        then: 'the state the register names, at its stage and attempts, with its round'
        state.position() == new Position.AtStage('review')
        state.attemptsUsed() == 2
        state.attempts().size() == 1
        state == TaskGitFixture.real().store().readRecordedState(cloneDir, 'PROJ-1').get()
        events.isEmpty()
    }

    // FR16, D14: a task the clone holds no register for has no recorded state, and that is no fault
    def "FR16: a task with no register reads as none, with no warning"() {
        when:
        def events = []
        TaskState state = null
        events = LogCaptureSupport.capture(RecordedStateRead, Level.WARN) {
            state = read.read(cloneDir, 'NEVER-1')
        }

        then:
        state == null
        events.isEmpty()
    }

    // FR16, D14: a read that failed is none and one WARN naming the task, with the failure; it never
    //     throws, so a failure arm cannot turn into a second crash on its own report
    def "FR16: a failed read is none and one coded warning naming the task, with the failure"() {
        given: 'a store whose read did not run to its own exit'
        def failing = RecordedStateFixtures.failing(new IllegalStateException('register read cut off'))

        when:
        def events = []
        TaskState state = null
        events = LogCaptureSupport.capture(RecordedStateRead, Level.WARN) {
            state = failing.read(cloneDir, 'PROJ-1')
        }

        then:
        noExceptionThrown()
        state == null
        events.size() == 1
        events[0].level == Level.WARN
        events[0].formattedMessage.startsWith(OperatorEvent.SUMMARY_STATE_UNREADABLE.head())
        events[0].formattedMessage.contains('PROJ-1')
        events[0].throwableProxy.message == 'register read cut off'
    }
}
