package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.LifecycleEvents
import com.github.oinsio.gnomish.app.take.AdvisoryNote
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.Decision
import com.github.oinsio.gnomish.domain.engine.DecisionScope
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.RunChange
import com.github.oinsio.gnomish.domain.engine.RunCommand
import com.github.oinsio.gnomish.domain.engine.RunRefusal
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.TaskRun
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.fixture.RuleFreeLaw
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR5, FR8, NFR-R1 of add-decision-arbiter (design D7, D9, D12 steps 4 and 5); FR14 of
 * model-task-run-aggregate (design D17, D23): an arbiter's decision is applied as the event "arbiter
 * decided" through the run's lifecycle port, then announced, intent before effect, and the log
 * answers with the run the write applied. A failing write announces nothing, an answer other than
 * an applied run is a fault, and the log of a run with none attached refuses.
 */
class DecisionLogSpec extends Specification {

    static final Decision DECISION = new Decision('keep it', 'build', 'claude@built-in', null, DecisionScope.TASK)
    static final TaskContext CONTEXT = new TaskContext('PROJ-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), [])
    static final TaskRun APPLIED = new TaskRun(CONTEXT.withDecision(DECISION), StartStates.at('build').decided(), null, null, false)

    LifecycleEvents events = Mock()
    AdvisoryNote note = Mock()

    // FR8, D12: the decision commit lands first, the note second, each once
    def "FR8: recording applies the arbiter's decision, then posts the note, and returns the applied run"() {
        when:
        def run = new DecisionLog(events, note).record('PROJ-1', DECISION, RuleFreeLaw.DEFINITION)

        then:
        1 * events.apply('PROJ-1', new RunCommand.ArbiterDecided(DECISION, RuleFreeLaw.DEFINITION)) >> new RunChange.Applied(APPLIED)

        then:
        1 * note.post('PROJ-1')
        0 * _

        and:
        run.is(APPLIED)
    }

    // NFR-R1: no note announces a decision no branch records
    def "NFR-R1: a failing write throws and posts no note"() {
        given:
        events.apply(*_) >> {
            throw new IllegalStateException('push failed')
        }

        when:
        new DecisionLog(events, note).record('PROJ-1', DECISION, RuleFreeLaw.DEFINITION)

        then:
        thrown(IllegalStateException)
        0 * note.post(_)
    }

    // D23: an arbiter's decision is applied or refused; any other answer is a fault and announces nothing
    def "D23: an answer of #kind cannot arise for a decision, throws and posts no note"() {
        given:
        events.apply(*_) >> answer

        when:
        new DecisionLog(events, note).record('PROJ-1', DECISION, RuleFreeLaw.DEFINITION)

        then:
        def e = thrown(IllegalStateException)
        e.message == "an arbiter's decision on task PROJ-1 ${detail}".toString()
        0 * note.post(_)

        where:
        kind | answer | detail
        'Unchanged' | new RunChange.Unchanged(APPLIED) | 'changed nothing'
        'StillAsked' | new RunChange.StillAsked(new EscalationReport.DecisionNeeded(UntrustedText.agent('q?'), ConsultOptions.ofGnome([]), [])) | 'is still asked'
        'Refused' | new RunChange.Refused(RunRefusal.OUTCOME_RECORDED) | 'was refused OUTCOME_RECORDED'
    }

    // D23: the Local Default of an assembly that attached none; the run's end is ConsultRoundRecordSpec's
    def "D23: the unattached log refuses to record and announces nothing"() {
        when:
        DecisionLog.unattached().record('PROJ-1', DECISION, RuleFreeLaw.DEFINITION)

        then:
        def e = thrown(IllegalStateException)
        e.message == 'no decision log is attached to this run, so the decision on task PROJ-1 cannot be recorded'
    }

    // FR8: a run with no tracker announces nothing
    def "FR8: the run's announcement posts nothing and does not throw"() {
        when:
        AdvisoryNote.NONE.post('PROJ-1')

        then:
        noExceptionThrown()
    }
}
