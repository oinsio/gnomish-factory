package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.adapter.agent.runner.FakeDialect
import com.github.oinsio.gnomish.adapter.law.PipelineLaw
import com.github.oinsio.gnomish.app.port.TaskRepository
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.StartStates

/**
 * A decided consult lands through the task's one decision append (FR5, design D7, D12 of
 * add-decision-arbiter): {@link ConsultRound#record} hands the decision and the reset state to {@code
 * TaskRepository.appendDecision} of the repository the run's assembly attached, unchanged and in one
 * call; the in-place run attaches none and writes nothing.
 */
class ConsultRoundRecordSpec extends ConsultRoundSpecBase {

    static final Decision DECISION = new Decision('keep it', 'plan', 'claude', null, DecisionScope.TASK)
    static final TaskState RESET = StartStates.at('plan')

    // FR5, D7, D12: the decision and its reset are one appendDecision of the attached repository
    def "FR5: a decided consult is recorded through the attached repository's one decision append"() {
        given:
        decisionLog = Mock(TaskRepository)
        def dialect = new FakeDialect()

        when:
        consults(onHost(dialect), dialect, PipelineLaw.ofContent(['rules.md': RULES])).record('TASK-1', DECISION, RESET)

        then:
        1 * decisionLog.appendDecision('TASK-1', DECISION, RESET)
        0 * decisionLog._
        agentLaunches.isEmpty()
    }

    // FR5: the in-place run has no durable medium; recording writes nothing and does not refuse
    def "FR5: with no repository attached, recording writes nothing"() {
        given:
        def dialect = new FakeDialect()

        when:
        consults(onHost(dialect), dialect, PipelineLaw.ofContent(['rules.md': RULES])).record('TASK-1', DECISION, RESET)

        then:
        noExceptionThrown()
        agentLaunches.isEmpty()
    }
}
