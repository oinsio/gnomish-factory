package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.untrustedtext.UntrustedText

/**
 * NFR-O1 of add-decision-arbiter (design D17 as amended at task 8.3): every consult the engine
 * issues on the live path leaves through the event stream as one {@link EngineEvent.ArbiterConsulted}
 * — the asking round's key, the consult as the round records it, and the gnome's question — emitted
 * before the asking round's commit; a request no arbiter is asked about emits none. The line the
 * event becomes is the logging listener's, read in {@code :application}'s {@code
 * ArbiterConsultLineSpec}.
 */
class DecisionTransitionConsultEventSpec extends DecisionTransitionSpecBase {

    private List<EngineEvent.ArbiterConsulted> consulted() {
        listener.events.findAll {
            it instanceof EngineEvent.ArbiterConsulted
        } as List<EngineEvent.ArbiterConsulted>
    }

    def "NFR-O1: a consult that ends #kind emits one event carrying the round's key, the recorded consult and the question"() {
        given:
        executor.scripted << asks()
        if (decides) {
            executor.scripted << completed()
            builtinRunner.scripted << new Verdict.Pass(null, [])
        }
        arbiter.outcomes << outcome

        when:
        run(pipeline(stage('plan')))

        then:
        def events = consulted()
        events.size() == 1
        with(events[0]) {
            key() == new AttemptKey('TASK-1', 'plan', 0)
            taskId() == 'TASK-1'
            question() == UntrustedText.agent('Keep the old endpoint?')
            consult().author() == 'claude'
            consult().scope() == DecisionScope.TASK
            consult().at() == clock.instant()
        }
        events[0].consult().outcome().getClass() == recorded

        and: 'the event precedes the asking round commit'
        def index = listener.events.indexOf(events[0])
        listener.events.findIndexOf {
            it instanceof EngineEvent.AttemptFinished
        } > index

        where:
        kind | decides | outcome | recorded
        'decided' | true | decided() | RecordedConsult.Decided
        'cannot-decide' | false | new ConsultOutcome.CannotDecide(UntrustedText.agent('no rule covers it'), CONSULT_USAGE, []) | RecordedConsult.CannotDecide
        'cannot-consult' | false | new ConsultOutcome.CannotConsult(UntrustedText.factory('transport error'), ExecutorUsage.none(), []) | RecordedConsult.CannotConsult
    }

    def "NFR-O1: a request on a stage with no arbiter is no consult and emits no event"() {
        given:
        executor.scripted << asks()

        when:
        run(pipeline(stage('plan', null)))

        then:
        arbiter.consults.isEmpty()
        consulted().isEmpty()
    }
}
