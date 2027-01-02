package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.TaskRepository
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.RunRefusal
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * {@code CheckpointApproval.continuePause} away from a gate (FR7 of make-checkpoint-gate-durable;
 * design D17 as amended of model-task-run-aggregate): a legacy {@code paused} outcome recorded past
 * its stage is returned with no reply, and the state the continuation runs from is the state of the
 * run the write applied — the recorded one, kept (row 14 of the state table). An answer a return of
 * a pause cannot have is an internal fault, never a continuation.
 */
class CheckpointApprovalContinuePauseSpec extends Specification {

    private static final TaskRun RUN = new TaskRun(CheckpointMechanicsFixtures.context(), StartStates.at('build'),
    new RecordedOutcome.Paused('build'), null, false)

    // FR7: the legacy pause is consumed by the one return, its state kept as recorded
    def "a pause recorded past its stage is returned with no reply and continues from the applied run"() {
        given:
        def repository = new RunRepositoryDouble(RUN)

        when:
        def continued = CheckpointApproval.continuePause(repository, RUN, CheckpointMechanicsFixtures.gatedPipeline(), Optional.empty()).run()

        then:
        repository.commands == [
            new RunCommand.ReturnWithoutReply()
        ]
        repository.commits == 1
        continued == repository.run
        continued.state() == StartStates.at('build')
        repository.run.outcome() == null
    }

    // Design D17 as amended: a return lands an applied run or throws the write's refusal
    def "an answer the return of a pause cannot have (#detail) is an internal fault"() {
        given:
        def repository = Stub(TaskRepository) {
            apply('PROJ-1', new RunCommand.ReturnWithoutReply()) >> answer
        }

        when:
        CheckpointApproval.continuePause(repository, RUN, CheckpointMechanicsFixtures.gatedPipeline(), Optional.empty())

        then:
        def fault = thrown(IllegalStateException)
        fault.message == "the return of the paused task PROJ-1 ${detail}".toString()

        where:
        answer | detail
        new RunChange.Unchanged(RUN) | 'changed nothing'
        new RunChange.StillAsked(new EscalationReport.DecisionNeeded(UntrustedText.agent('Q?'), ConsultOptions.ofGnome([]))) | 'is still asked'
        new RunChange.Refused(RunRefusal.NO_OUTCOME) | 'was refused NO_OUTCOME'
    }
}
