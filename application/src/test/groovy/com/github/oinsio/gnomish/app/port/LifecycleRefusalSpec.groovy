package com.github.oinsio.gnomish.app.port

import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.RunRefusal
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.fake.Replies
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * FR14 of model-task-run-aggregate (design D12 and D23, task 9.3a): {@link LifecycleRefusal#of} is the
 * one owner of which exception a refused lifecycle event is thrown as, for every writer of the
 * event.
 */
class LifecycleRefusalSpec extends Specification {

    static final String TASK = 'PROJ-1'
    static final TaskContext CONTEXT = new TaskContext(TASK, UntrustedText.tracker('t'), UntrustedText.tracker('b'), [])
    static final Position.AwaitingApproval GATE = new Position.AwaitingApproval('build')
    static final Decision REPLY = new Decision('go', 'build', 'alice', Instant.parse('2026-12-18T10:00:00Z'), DecisionScope.TASK)
    static final RecordedOutcome ABORTED = new RecordedOutcome.Aborted('PROJ-1/build/0', UntrustedText.subprocess('disk full'))

    static TaskRun run(RecordedOutcome outcome) {
        new TaskRun(CONTEXT, StartStates.at('build'), outcome, null, false)
    }

    def "FR14: #refusal is thrown as a resumed-write refusal with the message #message"() {
        when:
        def refused = LifecycleRefusal.of(TASK, run(outcome), refusal, Replies.returned(REPLY, RuleFreeLaw.DEFINITION))

        then:
        refused instanceof ResumedWriteRefusedException
        refused.message == message

        where:
        refusal | outcome | message
        RunRefusal.NO_OUTCOME | null | new ResumedWriteRefusedException(TASK).message
        RunRefusal.NOT_AN_ESCALATION | ABORTED | new ResumedWriteRefusedException(TASK, ABORTED).message
        RunRefusal.OUTCOME_RECORDED | new RecordedOutcome.Completed() | new ResumedWriteRefusedException(TASK, new RecordedOutcome.Completed()).message
        RunRefusal.REPLY_AT_GATE | new RecordedOutcome.Paused('build') | new ResumedWriteRefusedException(TASK, new RecordedOutcome.Paused('build')).message
        RunRefusal.REPLY_AT_GATE | null | new ResumedWriteRefusedException(TASK).message
    }

    def "FR14: an approval away from its gate is thrown as an approval refusal naming the gate and the run's position"() {
        when:
        def refused = LifecycleRefusal.of(TASK, run(null), RunRefusal.NOT_AT_GATE,
                new RunCommand.Approve(GATE, StartStates.declaring('build')))

        then:
        refused instanceof CheckpointApprovalRefusedException
        (refused as CheckpointApprovalRefusedException).actualPosition() == new Position.AtStage('build')
        refused.message == new CheckpointApprovalRefusedException(TASK, GATE, new Position.AtStage('build')).message
    }

    def "FR14: a refusal away from a gate of an event that is no approval is a fault of the caller"() {
        when:
        LifecycleRefusal.of(TASK, run(null), RunRefusal.NOT_AT_GATE, new RunCommand.ReturnWithoutReply())

        then:
        def fault = thrown(IllegalStateException)
        fault.message == 'only an approval is refused as away from its gate, not ' + new RunCommand.ReturnWithoutReply()
    }
}
