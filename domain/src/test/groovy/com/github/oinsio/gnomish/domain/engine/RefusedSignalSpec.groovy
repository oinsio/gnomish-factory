package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.SignalFindings
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import spock.lang.Specification

/**
 * What a recorded refusal may carry (design D11 of add-signal-transitions; FR7, FR9): the rule and the
 * source of the signal, and findings only when a round gave the signal.
 */
class RefusedSignalSpec extends Specification {

    static final RuleRef RULE = new RuleRef('review', new Signal('needs-revision'))

    def "FR7: a refusal of a round's signal keeps the findings in the order written, and no one can change them"() {
        given:
        def given = SignalFindings.TWO.toList()
        def refused = new RefusedSignal(new EntryReason(RULE, SignalSource.STAGE), given)

        when:
        given.clear()

        then:
        refused.findings() == SignalFindings.TWO

        when:
        refused.findings().clear()

        then:
        thrown(UnsupportedOperationException)
    }

    def "FR9: findings beside the signal of #source are refused, and none are accepted"() {
        given:
        def reason = new EntryReason(RULE, source)

        expect:
        new RefusedSignal(reason, []).findings().isEmpty()

        when:
        new RefusedSignal(reason, [SignalFindings.PLAIN])

        then:
        def e = thrown(IllegalArgumentException)
        e.message == "RefusedSignal.findings must be empty for a decision's signal, got the source ${source.wire()}"

        where:
        source << [
            SignalSource.ARBITER,
            SignalSource.HUMAN
        ]
    }
}
