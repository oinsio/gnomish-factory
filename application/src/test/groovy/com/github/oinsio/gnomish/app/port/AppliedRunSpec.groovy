package com.github.oinsio.gnomish.app.port

import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.MismatchCause
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.RunRefusal
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR14 of model-task-run-aggregate (design D17 and D12): {@link AppliedRun#of} is the one owner of
 * the fact "the write applied the event, or the contract is broken", for every caller whose event
 * has no other answer.
 */
class AppliedRunSpec extends Specification {

    static final TaskContext CONTEXT = new TaskContext('PROJ-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), [])
    static final TaskRun RUN = new TaskRun(CONTEXT, StartStates.at('build'), null, null, false)

    // D17: an applied event gives its run
    def "an applied answer gives the run the write applied"() {
        expect:
        AppliedRun.of(new RunChange.Applied(RUN), 'the return of task PROJ-1').is(RUN)
    }

    // D17: every other answer is a write that broke its contract, named with the subject and the answer
    def "an answer of #answer.class.simpleName throws, naming the subject and what was answered"() {
        when:
        AppliedRun.of(answer, 'the return of task PROJ-1')

        then:
        def fault = thrown(IllegalStateException)
        fault.message == "the return of task PROJ-1 ${detail}".toString()

        where:
        answer | detail
        new RunChange.Unchanged(RUN) | 'changed nothing'
        new RunChange.StillAsked(new EscalationReport.DecisionNeeded(UntrustedText.agent('Q?'), ConsultOptions.ofGnome([]))) | 'is still asked'
        new RunChange.Mismatched(new EscalationReport.PipelineMismatch(new MismatchCause.StaleStage(UntrustedText.branchDocument('retired')))) | 'met a pipeline mismatch'
        new RunChange.Refused(RunRefusal.NO_OUTCOME) | 'was refused NO_OUTCOME'
    }
}
