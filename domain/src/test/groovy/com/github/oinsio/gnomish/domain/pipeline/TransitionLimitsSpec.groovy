package com.github.oinsio.gnomish.domain.pipeline

import spock.lang.Specification

/**
 * TransitionLimits: the two configured transition limits of a pipeline, resolved like the attempt
 * limit (design D6 of add-signal-transitions). The rule limit applies to every rule that declares
 * no limit of its own; the task limit bounds the task. The record is inert data: that a resolved
 * limit is at least 1 is judged at load, never by a throwing constructor.
 * Implements FR7 of add-signal-transitions.
 */
class TransitionLimitsSpec extends Specification {

    private static TransitionRule rule(Integer limit) {
        new TransitionRule(new Signal('needs-revision'), 'implement', [SignalSource.STAGE] as Set, limit == null ? OptionalInt.empty() : OptionalInt.of(limit), Optional.empty())
    }

    // FR7: the defaults of D6 are rule 5 and task 15
    def "FR7: the defaults are a rule limit of 5 and a task limit of 15"() {
        expect:
        TransitionLimits.DEFAULTS == new TransitionLimits(5, 15)
        TransitionLimits.resolve(OptionalInt.empty(), OptionalInt.empty()) == TransitionLimits.DEFAULTS
    }

    // FR7: a configured value replaces its default, each key on its own
    def "FR7: a configured rule limit #rule and task limit #task resolve to #expected"() {
        expect:
        TransitionLimits.resolve(rule, task) == expected

        where:
        rule | task || expected
        OptionalInt.of(4) | OptionalInt.empty() || new TransitionLimits(4, 15)
        OptionalInt.empty() | OptionalInt.of(9) || new TransitionLimits(5, 9)
        OptionalInt.of(0) | OptionalInt.of(0) || new TransitionLimits(0, 0)
    }

    // FR7: a rule's own limit wins over the configured rule limit; a rule with none takes it
    def "FR7: a rule's resolved limit is its own limit when it declares one, else the configured rule limit"() {
        given:
        def limits = new TransitionLimits(4, 15)

        expect:
        limits.ruleLimitFor(rule(2)) == 2
        limits.ruleLimitFor(rule(null)) == 4
    }
}
