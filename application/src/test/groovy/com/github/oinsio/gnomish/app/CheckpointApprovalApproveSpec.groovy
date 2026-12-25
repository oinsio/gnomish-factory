package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.CheckpointApprovalRefusedException
import com.github.oinsio.gnomish.app.port.TaskRepository
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.RunRefusal
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * {@code CheckpointApproval.approve} (FR3 of make-checkpoint-gate-durable; design D17 of
 * model-task-run-aggregate): the approval is the {@code Approve} command applied through the
 * lifecycle port, naming the gate read off the tip and the pinned definition, and the state the
 * continuation runs from is the state of the run the write applied. The caller computes no state.
 */
class CheckpointApprovalApproveSpec extends Specification {

    private static final Position.AwaitingApproval GATE = new Position.AwaitingApproval('build')

    private static final TaskRun RUN = new TaskRun(CheckpointMechanicsFixtures.context(),
    CheckpointMechanicsFixtures.gatedAt('build'), new RecordedOutcome.Paused('build'), null, true)

    // FR3: one Approve, the tip's gate and the pinned definition; the continuation runs from the applied run
    def "the approval applies Approve once and continues from the state of the applied run"() {
        given:
        def repository = new RunRepositoryDouble(RUN)

        when:
        def approved = CheckpointApproval.approve(repository, 'PROJ-1', CheckpointMechanicsFixtures.gatedAt('build'),
                CheckpointMechanicsFixtures.gatedPipeline())

        then:
        repository.commands == [
            new RunCommand.Approve(GATE, CheckpointMechanicsFixtures.gatedPipeline())
        ]
        repository.commits == 1
        approved == repository.run.state()
        approved.position() == new Position.AtStage('test')
        repository.run.outcome() == null
    }

    // FR3: a state that is not at a gate has nothing to approve; nothing is applied
    def "a state that is not at a gate applies nothing"() {
        given:
        def repository = Mock(TaskRepository)

        when:
        CheckpointApproval.approve(repository, 'PROJ-1', StartStates.at('test'), CheckpointMechanicsFixtures.gatedPipeline())

        then:
        def fault = thrown(IllegalStateException)
        fault.message.contains('PROJ-1')
        0 * repository._
    }

    // FR3, NFR-R2: a refusal decided on the tip arrives as the write's exception, unchanged
    def "a refused approval propagates the write's exception"() {
        given:
        def refusal = new CheckpointApprovalRefusedException('PROJ-1', GATE, new Position.AtStage('test'))
        def repository = Stub(TaskRepository) {
            apply(*_) >> {
                throw refusal
            }
        }

        when:
        CheckpointApproval.approve(repository, 'PROJ-1', CheckpointMechanicsFixtures.gatedAt('build'),
                CheckpointMechanicsFixtures.gatedPipeline())

        then:
        def thrown = thrown(CheckpointApprovalRefusedException)
        thrown.is(refusal)
    }

    // Design D17: an approval lands an applied run or throws the write's refusal
    def "an answer an approval cannot have (#detail) is an internal fault"() {
        given:
        def repository = Stub(TaskRepository) {
            apply('PROJ-1', new RunCommand.Approve(GATE, CheckpointMechanicsFixtures.gatedPipeline())) >> answer
        }

        when:
        CheckpointApproval.approve(repository, 'PROJ-1', CheckpointMechanicsFixtures.gatedAt('build'),
                CheckpointMechanicsFixtures.gatedPipeline())

        then:
        def fault = thrown(IllegalStateException)
        fault.message == "the approval of the gate of PROJ-1 ${detail}".toString()

        where:
        answer | detail
        new RunChange.Unchanged(RUN) | 'changed nothing'
        new RunChange.StillAsked(new EscalationReport.DecisionNeeded(UntrustedText.agent('Q?'), [])) | 'is still asked'
        new RunChange.Refused(RunRefusal.NOT_AT_GATE) | 'was refused NOT_AT_GATE'
    }
}
