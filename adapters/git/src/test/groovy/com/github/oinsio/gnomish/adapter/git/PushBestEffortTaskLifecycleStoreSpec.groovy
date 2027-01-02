package com.github.oinsio.gnomish.adapter.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.git.TaskLifecycleStore
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.PassPipelines
import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR1, FR2, NFR-O1 of fix-lifecycle-push (design D1's port-shape note): the wider host-side port
 * gets the same push after each of the base lifecycle writes, plus one after each of the
 * tracker-write-confirmed and cleanup commits that only this port records. FR1, FR2 of
 * fix-untruthful-operator-reports: a failed push of either names the write by its event's word.
 * Shares {@link LifecyclePushFixture} with the {@code TaskRepository} decorator's own specs.
 */
class PushBestEffortTaskLifecycleStoreSpec extends Specification implements LifecyclePushFixture {

    @TempDir
    Path tempDir

    def setup() {
        initLifecyclePushFixture()
    }

    private TaskLifecycleStore decorated(TaskLifecycleStore delegate) {
        new PushBestEffortTaskLifecycleStore(delegate, git, cloneDir, VirtualTimeGitRetries.gitInfrastructure(), new VirtualClock())
    }

    // Scenario: git/git-task-persistence / Each lifecycle operation pushes once
    def "the confirm-terminal-write commit reaches origin"() {
        given:
        def delegate = Mock(TaskLifecycleStore)
        def store = decorated(delegate)
        String recorded = null

        when:
        store.confirmTerminalWrite(TASK_ID)

        then:
        1 * delegate.confirmTerminalWrite(TASK_ID) >> {
            recorded = commitOnTaskBranch('confirmed')
        }
        remoteTip() == Optional.of(recorded)
    }

    // Scenario: git/git-task-persistence / A push names the write it carries
    def "a failed #label push names the write by its event's word in its single WARN"() {
        given:
        FixtureGitConfig.setRemoteUrl(cloneDir, 'origin', tempDir.resolve('nowhere.git').toString())
        def delegate = Mock(TaskLifecycleStore)
        def store = decorated(delegate)

        when:
        def events = capture { write.call(store) }

        then:
        1 * delegate."$delegated"(TASK_ID) >> {
            commitOnTaskBranch(label)
        }
        noExceptionThrown()

        and:
        events.size() == 1
        events[0].level == Level.WARN
        events[0].formattedMessage.contains("taskId=${TASK_ID}")
        events[0].formattedMessage.contains("branch=${BRANCH}")
        events[0].formattedMessage.contains("event=${word}")

        where:
        label | delegated | word | write
        'confirmation' | 'confirmTerminalWrite' | 'write-confirmed' | { TaskLifecycleStore s ->
            s.confirmTerminalWrite(TASK_ID)
        }
        'cleanup' | 'finishCleanup' | 'cleanup' | { TaskLifecycleStore s ->
            s.finishCleanup(TASK_ID)
        }
    }

    // Scenario: git/git-task-persistence / Each lifecycle operation pushes once
    def "the base lifecycle writes push exactly as the narrower port's decorator does"() {
        given:
        def delegate = Mock(TaskLifecycleStore)
        def store = decorated(delegate)
        String recorded = null

        when:
        write.call(store)

        then: 'the write reached THAT delegate method — named per row'
        // `*_` rather than a fixed arity: createTask takes four arguments (context, the start
        // commit, the base pin and the initial state the STARTED commit carries, FR3), apply two.
        1 * delegate."$delegated"(*_) >> {
            recorded = commitOnTaskBranch(label)
            null
        }
        remoteTip() == Optional.of(recorded)

        where:
        label | delegated | write
        'started' | 'createTask' | { TaskLifecycleStore s ->
            s.createTask(new TaskContext(TASK_ID, UntrustedText.tracker('t'), UntrustedText.tracker('b'), []), TaskStart.ANY, TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('work'))
        }
        'resumed' | 'apply' | { TaskLifecycleStore s ->
            s.apply(TASK_ID, Replies.returned(new Decision('go', null, null, Instant.EPOCH, DecisionScope.TASK), RuleFreeLaw.DEFINITION))
        }
        'approved' | 'apply' | { TaskLifecycleStore s ->
            s.apply(TASK_ID, new RunCommand.Approve(new Position.AwaitingApproval('work'), PassPipelines.gated('work')))
        }
        'resumed write' | 'apply' | { TaskLifecycleStore s ->
            s.apply(TASK_ID, new RunCommand.ReturnWithoutReply())
        }
        'paused' | 'apply' | { TaskLifecycleStore s ->
            s.apply(TASK_ID, new RunCommand.End(RecordedOutcome.of(new TaskOutcome.Paused(StartStates.at('work'), FinalContextFixture.ANY, 'work')), TrackerWrite.OWED))
        }
    }

    // FR14 of model-task-run-aggregate (design D17): the event port pushes as the narrower port's decorator does
    def "apply reaches the delegate's apply, its commit reaches origin and its answer is returned"() {
        given:
        def delegate = Mock(TaskLifecycleStore)
        def store = decorated(delegate)
        def command = new RunCommand.ReturnWithoutReply()
        def change = new RunChange.Unchanged(PushBestEffortTaskRepositorySpec.RUN)
        String recorded = null

        when:
        def answer = store.apply(TASK_ID, command)

        then:
        1 * delegate.apply(TASK_ID, command) >> {
            recorded = commitOnTaskBranch('resumed')
            change
        }
        answer.is(change)
        remoteTip() == Optional.of(recorded)
    }
}
