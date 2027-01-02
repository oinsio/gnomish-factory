package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.SignalSource

/**
 * When a signalled pass is announced (NFR-O1 of add-signal-transitions): {@link
 * EngineEvent.TransitionTaken} once, after the round's commit landed it, and never by a run that
 * starts from the recorded transition or whose commit failed.
 */
class SignalledPassEventSpec extends SignalledPassSpecBase {

    // Scenario: pipeline/stage-transitions / A transition taken is logged once
    def "NFR-O1: the transition is announced once, after the round's commit landed it"() {
        given:
        passes('needs-revision', null, null)

        when:
        run(LAW, StartStates.at('review'))

        then:
        taken() == [
            new EngineEvent.TransitionTaken('TASK-1',
            new EntryReason(new RuleRef('review', NEEDS_REVISION), SignalSource.STAGE), 'implement', 2)
        ]
        listener.events.indexOf(taken()[0]) == listener.events.findIndexOf {
            it instanceof EngineEvent.AttemptFinished
        } + 1
    }

    // Scenario: pipeline/stage-transitions / A recovered transition is not logged again
    def "NFR-O1, NFR-R1: a run that starts from the recorded transition runs the target and announces nothing"() {
        given: 'the state the transition commit recorded'
        passes('needs-revision', null, null)
        run(LAW, StartStates.at('review'))
        def recorded = persistence.entries[0].state
        listener.events.clear()
        executor.requests.clear()
        passes(null, null)

        when:
        def outcome = run(LAW, recorded)

        then:
        stagesRun() == ['implement', 'review']
        taken().isEmpty()
        (outcome as TaskOutcome.Completed).finalState().transitions() == recorded.transitions()
    }

    def "NFR-O1: a transition whose commit did not land is not announced and the run aborts"() {
        given:
        passes('needs-revision')
        persistence.failOnCall = 1

        when:
        def outcome = run(LAW, StartStates.at('review'))

        then:
        outcome instanceof TaskOutcome.Aborted
        stagesRun() == ['review']
        taken().isEmpty()
    }
}
