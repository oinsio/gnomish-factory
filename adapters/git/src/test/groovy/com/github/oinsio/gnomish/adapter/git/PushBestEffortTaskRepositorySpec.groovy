package com.github.oinsio.gnomish.adapter.git

import com.github.oinsio.gnomish.app.port.TaskRepository
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.TrackerWrite
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR1, FR2 of fix-lifecycle-push: every lifecycle write a task records is followed by one
 * best-effort push of the task branch, before the call returns to its caller — so a caller that
 * signals a tracker write next does so after the replication attempt.
 *
 * <p>What the decorator does when the push, or the write beneath it, FAILS is the sibling {@link
 * PushBestEffortTaskRepositoryFailureSpec}; both share {@link LifecyclePushFixture}.
 */
class PushBestEffortTaskRepositorySpec extends Specification implements LifecyclePushFixture {

    @TempDir
    Path tempDir

    def setup() {
        initLifecyclePushFixture()
    }

    private TaskRepository decorated(TaskRepository delegate) {
        new PushBestEffortTaskRepository(delegate, git, cloneDir, VirtualTimeGitRetries.gitInfrastructure(), new VirtualClock())
    }

    def "createTask's commit reaches origin"() {
        given:
        def delegate = Mock(TaskRepository)
        def repository = decorated(delegate)
        String recorded = null

        when:
        repository.createTask(new TaskContext(TASK_ID, UntrustedText.tracker('title'), UntrustedText.tracker('body'), []), TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), StartStates.at('work'))

        then:
        1 * delegate.createTask(_, TaskStart.commit(cloneDir, 'HEAD'), TaskStart.pin('HEAD', BaseRule.LOCAL_HEAD), _) >> {
            recorded = commitOnTaskBranch('started')
        }
        remoteTip() == Optional.of(recorded)
    }

    def "appendDecision's commit reaches origin"() {
        given:
        def delegate = Mock(TaskRepository)
        def repository = decorated(delegate)
        String recorded = null

        when:
        repository.appendDecision(TASK_ID, new Decision('do it', null, null, Instant.parse('2026-01-01T00:00:00Z'), DecisionScope.TASK), StartStates.at('work'))

        then:
        1 * delegate.appendDecision(TASK_ID, _, _) >> {
            recorded = commitOnTaskBranch('resumed')
        }
        remoteTip() == Optional.of(recorded)
    }

    // FR3 of make-checkpoint-gate-durable: the approval is a lifecycle write like the others, so
    //     its commit is replicated before the call returns.
    def "approveCheckpoint's commit reaches origin"() {
        given:
        def delegate = Mock(TaskRepository)
        def repository = decorated(delegate)
        def gate = new Position.AwaitingApproval('work')
        String recorded = null

        when:
        repository.approveCheckpoint(TASK_ID, gate, StartStates.at('next'))

        then:
        1 * delegate.approveCheckpoint(TASK_ID, gate, StartStates.at('next')) >> {
            recorded = commitOnTaskBranch('approved')
        }
        remoteTip() == Optional.of(recorded)
    }

    // FR7 of make-checkpoint-gate-durable: the resumed write is a lifecycle write like the others,
    //     so its commit is replicated before the call returns.
    def "resumeFrom's commit reaches origin"() {
        given:
        def delegate = Mock(TaskRepository)
        def repository = decorated(delegate)
        String recorded = null

        when:
        repository.resumeFrom(TASK_ID, StartStates.at('work'))

        then:
        1 * delegate.resumeFrom(TASK_ID, StartStates.at('work')) >> {
            recorded = commitOnTaskBranch('resumed')
        }
        remoteTip() == Optional.of(recorded)
    }

    def "recordOutcome's commit reaches origin"() {
        given:
        def delegate = Mock(TaskRepository)
        def repository = decorated(delegate)
        String recorded = null

        when:
        repository.recordOutcome(TASK_ID, new TaskOutcome.Paused(StartStates.at('work'), FinalContextFixture.ANY, 'work'), TrackerWrite.OWED)

        then:
        1 * delegate.recordOutcome(TASK_ID, _, TrackerWrite.OWED) >> {
            recorded = commitOnTaskBranch('paused')
        }
        remoteTip() == Optional.of(recorded)
    }

    // Scenario: git/git-task-persistence / Park commit is pushed before the tracker signal
    def "the push happens before the lifecycle call returns, so a following tracker write sees it"() {
        given:
        def delegate = Mock(TaskRepository)
        def repository = decorated(delegate)
        String recorded = null

        when:
        repository.recordOutcome(TASK_ID, new TaskOutcome.Escalated(StartStates.at('work'), FinalContextFixture.ANY,
                new EscalationReport.DecisionNeeded(UntrustedText.agent('continue?'), [
                    UntrustedText.agent('yes'),
                    UntrustedText.agent('no')
                ])), TrackerWrite.OWED)
        def tipAtReturn = remoteTip()

        then:
        1 * delegate.recordOutcome(TASK_ID, _, TrackerWrite.OWED) >> {
            recorded = commitOnTaskBranch('escalated')
        }
        tipAtReturn == Optional.of(recorded)
    }

    // FR14 of model-task-run-aggregate (design D17): the event port is a lifecycle write like the
    //     others; an event the run already records pushes too, as the outcome record's no-op did.
    def "apply's commit reaches origin and the run's #kind answer is returned"() {
        given:
        def delegate = Mock(TaskRepository)
        def repository = decorated(delegate)
        def command = new RunCommand.ReturnWithoutReply()
        String recorded = null

        when:
        def answer = repository.apply(TASK_ID, command)

        then:
        1 * delegate.apply(TASK_ID, command) >> {
            recorded = commitOnTaskBranch('resumed')
            change
        }
        answer.is(change)
        remoteTip() == Optional.of(recorded)

        where:
        kind | change
        'applied' | new RunChange.Applied(RUN)
        'unchanged' | new RunChange.Unchanged(RUN)
    }

    // FR14 of model-task-run-aggregate (design D17): a bare return of a question landed nothing.
    def "a still-asked return pushes nothing"() {
        given:
        commitOnTaskBranch('pre-existing')
        def delegate = Mock(TaskRepository)
        def repository = decorated(delegate)
        def asked = new RunChange.StillAsked(QUESTION)

        when:
        def answer = repository.apply(TASK_ID, new RunCommand.ReturnWithoutReply())

        then:
        1 * delegate.apply(TASK_ID, _) >> asked
        answer.is(asked)
        remoteTip() == Optional.empty()
    }

    static final EscalationReport.DecisionNeeded QUESTION = new EscalationReport.DecisionNeeded(
    UntrustedText.agent('continue?'), [UntrustedText.agent('yes')])

    static final TaskRun RUN = new TaskRun(new TaskContext('T-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), []),
    StartStates.at('work'), new RecordedOutcome.Completed(), null, true)
}
