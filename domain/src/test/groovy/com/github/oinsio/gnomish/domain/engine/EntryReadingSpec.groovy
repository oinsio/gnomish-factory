package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.SignalledVisits
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * The one reading of what a stage is told about its entry: the current visit's reason joined with the
 * task's full decision list (FR12, design D13 as amended, D16 of add-signal-transitions).
 */
class EntryReadingSpec extends Specification {

    private static final Signal NEEDS_REVISION = new Signal('needs-revision')
    private static final RuleRef RULE = new RuleRef('review', NEEDS_REVISION)

    private static TaskContext recording(Decision... decisions) {
        new TaskContext('TASK-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), decisions as List)
    }

    private static Decision said(String body, Integer supersedes = null, DecisionScope scope = DecisionScope.TASK) {
        new Decision(body, 'review', 'someone', null, null, scope, supersedes, Optional.of(NEEDS_REVISION))
    }

    def "a visit no signal explains has no reason, whatever the task decided"() {
        expect:
        EntryReading.of(recording(said('A')), new StageVisit(4, opening)) == new EntryExplanation.NoReason()

        where:
        opening << VisitOpening.values().findAll {
            it != VisitOpening.SIGNALLED
        }
    }

    def "a signal a round gave is told with no decision, whatever the task decided"() {
        expect:
        EntryReading.of(recording(said('A')), SignalledVisits.opened(2, RULE, SignalSource.STAGE)) ==
                new EntryExplanation.BySignal(new EntryReason(RULE, SignalSource.STAGE), new EntryDecision.NotGiven(), [])
    }

    def "the decision of a #source is the one the visit names, not a later one with the same signal"() {
        given:
        def followed = said('rationale A')

        expect:
        EntryReading.of(recording(followed, said('rationale B')), SignalledVisits.opened(2, RULE, source, 1)) ==
                new EntryExplanation.BySignal(new EntryReason(RULE, source), new EntryDecision.Standing(1, followed), [])

        where:
        source << [
            SignalSource.ARBITER,
            SignalSource.HUMAN
        ]
    }

    def "the last decision of the list is found by its number"() {
        given:
        def last = said('B')

        expect:
        EntryReading.of(recording(said('A'), last), SignalledVisits.opened(2, RULE, SignalSource.HUMAN, 2)).decision() ==
                new EntryDecision.Standing(2, last)
    }

    def "a visit a #opening kept keeps the answer"() {
        given:
        def given = said('A')
        def visit = SignalledVisits.opened(2, RULE, SignalSource.ARBITER, 1).next(opening)

        expect:
        EntryReading.of(recording(given, said('go on')), visit).decision() == new EntryDecision.Standing(1, given)

        where:
        opening << [
            VisitOpening.RESUMED,
            VisitOpening.DECIDED
        ]
    }

    def "a decision of the scope stage, taken at the stage the task left, is read past the scope filter"() {
        given:
        def context = recording(said('A', null, DecisionScope.STAGE))

        expect:
        DecisionsInScope.of(context, 'implement').records().isEmpty()
        EntryReading.of(context, SignalledVisits.opened(2, RULE, SignalSource.ARBITER, 1)).decision() ==
                new EntryDecision.Standing(1, context.decisions()[0])
    }

    def "an overruled decision is answered by the number of the first that overruled it"() {
        expect:
        EntryReading.of(recording(said('A'), said('B'), said('C', 1), said('D', 1)), SignalledVisits.opened(2, RULE, SignalSource.ARBITER, 1)).decision() ==
                new EntryDecision.Overruled(1, 3)
    }

    def "a number the list has no decision for is refused, naming the visit and the number"() {
        when:
        EntryReading.of(recording(*([said('A')] * recorded)), SignalledVisits.opened(7, RULE, SignalSource.HUMAN, recorded + 1))

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == "visit 7 of task TASK-1 names decision #${recorded + 1} as the one that gave its signal, but the task records ${recorded} decision(s)"

        where:
        recorded << [0, 2]
    }

    def "an explanation refuses a source #source beside #decision"() {
        when:
        new EntryExplanation.BySignal(new EntryReason(RULE, source), decision, [])

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message.endsWith('source ' + source.wire())

        where:
        source | decision
        SignalSource.STAGE | new EntryDecision.Overruled(1, 2)
        SignalSource.ARBITER | new EntryDecision.NotGiven()
        SignalSource.HUMAN | new EntryDecision.NotGiven()
    }
}
