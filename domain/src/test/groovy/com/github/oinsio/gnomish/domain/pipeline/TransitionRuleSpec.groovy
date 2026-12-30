package com.github.oinsio.gnomish.domain.pipeline

import spock.lang.Specification

/**
 * TransitionRule, Signal, SignalSource and StageExit: the law's value types of signal transitions
 * (design D1, D2 of add-signal-transitions). A rule names a signal, the target stage, the sources
 * allowed to give the signal, an optional limit of its own and the option text offered to the
 * arbiter; a stage's exit is a declared stage or the end. The types are inert data: which rule is
 * well formed is the load checks' concern, never a constructor exception.
 * Implements FR1, FR2 of add-signal-transitions.
 */
class TransitionRuleSpec extends Specification {

    // FR1: the round trip covers every constant, so a source added on one side only fails here
    def "FR1: #source reads back from its own source word"() {
        expect:
        SignalSource.fromWire(source.wire()) == Optional.of(source)

        where:
        source << SignalSource.values()
    }

    // FR1: the words are the ones a manifest's `by` list spells, in the glossary's order
    def "FR1: the source words are stage, arbiter and human"() {
        expect:
        SignalSource.values()*.wire() == ['stage', 'arbiter', 'human']
    }

    // FR12, D13: which sources speak through a decision the task records
    def "a signal of #source is given by a decision: #given"() {
        expect:
        source.givenByDecision() == given

        where:
        source | given
        SignalSource.STAGE | false
        SignalSource.ARBITER | true
        SignalSource.HUMAN | true
    }

    // FR1: an unknown word, a constant's Java name and a differently cased word read as nothing
    def "FR1: the word '#token' names no signal source"() {
        expect:
        SignalSource.fromWire(token) == Optional.empty()

        where:
        token << [
            '',
            'gnome',
            'STAGE',
            'Human',
            ' arbiter'
        ]
    }

    // FR1: a rule exposes the five parts of the manifest's rule exactly
    def "FR1: a rule exposes its signal, target, sources, limit and option"() {
        when:
        def rule = new TransitionRule(new Signal('needs-revision'), 'implement',
                [
                    SignalSource.STAGE,
                    SignalSource.ARBITER
                ] as Set, OptionalInt.of(2), Optional.of('The plan needs revision'))

        then:
        rule.signal() == new Signal('needs-revision')
        rule.signal().name() == 'needs-revision'
        rule.target() == 'implement'
        rule.sources() == [
            SignalSource.STAGE,
            SignalSource.ARBITER
        ] as Set
        rule.limit() == OptionalInt.of(2)
        rule.option() == Optional.of('The plan needs revision')
    }

    // FR1: a rule with no limit of its own and no option carries neither
    def "FR1: a rule may declare no limit and no option"() {
        when:
        def rule = new TransitionRule(new Signal('needs-revision'), 'implement', [SignalSource.STAGE] as Set, OptionalInt.empty(), Optional.empty())

        then:
        rule.limit() == OptionalInt.empty()
        rule.option() == Optional.empty()
    }

    // FR1: the sources are copied and unmodifiable, so the law cannot change after load
    def "FR1: a rule's sources are isolated from the source set and immutable"() {
        given:
        def by = [SignalSource.STAGE] as Set<SignalSource>
        def rule = new TransitionRule(new Signal('needs-revision'), 'implement', by, OptionalInt.empty(), Optional.empty())

        when:
        by << SignalSource.HUMAN

        then:
        rule.sources() == [SignalSource.STAGE] as Set

        when:
        rule.sources() << SignalSource.HUMAN

        then:
        thrown(UnsupportedOperationException)
    }

    // FR1: an empty source list is a located load error, never a constructor exception
    def "FR1: a rule carries an empty source list without throwing"() {
        when:
        def rule = new TransitionRule(new Signal('needs-revision'), 'implement', [] as Set, OptionalInt.of(0), Optional.of(''))

        then:
        notThrown(Exception)
        rule.sources().isEmpty()
        rule.limit() == OptionalInt.of(0)
    }

    // FR1: rules and signals are plain values, compared by content
    def "FR1: rules and signals with the same components are equal values"() {
        expect:
        new Signal('needs-revision') == new Signal('needs-revision')
        new Signal('needs-revision') != new Signal('plan-invalid')
        new TransitionRule(new Signal('a'), 'implement', [SignalSource.STAGE] as Set, OptionalInt.empty(), Optional.empty()) ==
        new TransitionRule(new Signal('a'), 'implement', [SignalSource.STAGE] as Set, OptionalInt.empty(), Optional.empty())
    }

    // FR2: `exit: end` names the end, any other word a stage
    def "FR2: the exit word '#word' reads as #expected"() {
        expect:
        StageExit.fromWire(word) == expected

        where:
        word || expected
        'end' || new StageExit.End()
        'implement' || new StageExit.ToStage('implement')
        'End' || new StageExit.ToStage('End')
    }

    // FR2: each exit spells back the word it was read from
    def "FR2: the exit #exit spells the word '#word'"() {
        expect:
        exit.wire() == word
        StageExit.fromWire(exit.wire()) == exit

        where:
        exit || word
        new StageExit.End() || 'end'
        new StageExit.ToStage('review-plan') || 'review-plan'
    }

    // FR2: the end's word is the one constant the reader and the writer share
    def "FR2: the end's word is end"() {
        expect:
        StageExit.END == 'end'
    }
}
