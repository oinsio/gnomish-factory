package com.github.oinsio.gnomish.domain.pipeline

import spock.lang.Specification

/**
 * FR5, NFR-S1, NFR-S2 of add-signal-transitions (design D5): the closed list of signals the law lets
 * a source give at a stage.
 */
class StageSignalsSpec extends Specification {

    private static TransitionRule rule(String signal, SignalSource... sources) {
        new TransitionRule(new Signal(signal), 'implement', sources as Set, OptionalInt.empty(), Optional.empty())
    }

    private static StageDefinition stage(List<TransitionRule> rules) {
        def limits = new AutonomyLimits(1)
        new StageDefinition('review', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [], limits, AdvancementMode.AUTO, false, null, rules, Optional.empty())
    }

    def "NFR-S2: #source may give exactly #names, in declaration order"() {
        given:
        def review = stage([
            rule('needs-revision', SignalSource.STAGE, SignalSource.HUMAN),
            rule('plan-invalid', SignalSource.ARBITER),
            rule('approved', SignalSource.STAGE)
        ])

        expect:
        StageSignals.of(review, source)*.name() == names

        where:
        source || names
        SignalSource.STAGE || ['needs-revision', 'approved']
        SignalSource.ARBITER || ['plan-invalid']
        SignalSource.HUMAN || ['needs-revision']
    }

    def "NFR-S1: a stage with no rules gives no signal"() {
        expect:
        StageSignals.of(stage([]), SignalSource.STAGE) == []
    }
}
