package com.github.oinsio.gnomish.domain.engine

import java.time.Duration
import spock.lang.Specification

/**
 * FR12 of add-decision-arbiter (design D14 as amended 2026-12-07): {@link UsageFold#sameRequest} sums
 * the usage of the tries of one request issued again, in the usage fold's owner, with no value
 * special-cased — wall time added where both tries report one and kept where one does, tools appended,
 * models merged by id through {@link UsageFold#sameModel} (a cost absent in either try is absent in
 * the sum), {@code REPORTED} only when both tries are, and no model on an {@code ABSENT} sum. The
 * reported zero of a try that never reached its executor leaves the other try as it is by that rule.
 */
class UsageFoldSameRequestSpec extends Specification {

    static final TokenUsage A = new TokenUsage(1, 2, 3, 4)
    static final TokenUsage B = new TokenUsage(10, 20, 30, 40)
    static final ToolUsage EDIT = new ToolUsage('Edit', 1, Duration.ofMillis(5))
    static final ToolUsage READ = new ToolUsage('Read', 2, Duration.ofMillis(7))

    static ExecutorUsage reported(Long wallMillis, Map<String, ModelUsage> models, List<ToolUsage> tools = []) {
        new ExecutorUsage(wallMillis == null ? null : Duration.ofMillis(wallMillis), tools, models,
                UsageProvenance.REPORTED)
    }

    static ExecutorUsage absent(Long wallMillis, List<ToolUsage> tools = []) {
        new ExecutorUsage(wallMillis == null ? null : Duration.ofMillis(wallMillis), tools, [:],
        UsageProvenance.ABSENT)
    }

    static ModelUsage model(TokenUsage tokens, String cost) {
        new ModelUsage(tokens, cost == null ? null : new BigDecimal(cost))
    }

    // FR12, D14 as corrected 2026-12-07: a try that never reached its executor is the reported zero,
    // and the general rule alone leaves the other try as it is — no identity branch
    def "FR12: the reported zero summed on the #side leaves the reported try as it is"() {
        given:
        def usage = reported(5L, ['m': model(A, '0.5')], [EDIT])
        def zero = reported(null, [:])

        expect:
        sum(usage, zero) == usage

        where:
        side | sum
        'later side' | { u, z -> UsageFold.sameRequest(u, z) }
        'earlier side' | { u, z -> UsageFold.sameRequest(z, u) }
    }

    // FR12, D14 as corrected 2026-12-07: none() is ABSENT, a try that ran and reported nothing, never
    // the identity: summed with a reported try it leaves the request unreported, with no model
    def "FR12: none() summed on the #side makes the request ABSENT with no model"() {
        given:
        def usage = reported(5L, ['m': model(A, '0.5')], [EDIT])

        expect:
        sum(usage, ExecutorUsage.none()) == absent(5L, [EDIT])

        where:
        side | sum
        'later side' | { u, n -> UsageFold.sameRequest(u, n) }
        'earlier side' | { u, n -> UsageFold.sameRequest(n, u) }
    }

    // FR12, D14: the wall time is added where both tries report one, kept where one does
    def "FR12: wall times #first and #second sum to #sum"() {
        expect:
        UsageFold.sameRequest(reported(first, [:]), reported(second, [:])) == reported(sum, [:])

        where:
        first | second || sum
        100L | 50L || 150L
        100L | null || 100L
        null | 50L || 50L
        null | null || null
    }

    // FR12, D14: the tools of both tries are appended, the earlier try's first
    def "FR12: the tools of both tries are appended in try order"() {
        expect:
        UsageFold.sameRequest(reported(1L, [:], [EDIT]), reported(1L, [:], [READ, EDIT])).tools() == [EDIT, READ, EDIT]
    }

    // FR12, D14: the models are merged by id, a model one try reports kept as it is
    def "FR12: models are merged by id, the tokens of a shared model summed"() {
        when:
        def sum = UsageFold.sameRequest(
                reported(1L, ['m': model(A, '0.25'), 'only-first': model(A, '0.1')]),
                reported(1L, ['m': model(B, '0.5'), 'only-second': model(B, null)]))

        then:
        sum.byModel() == [
            'm': model(new TokenUsage(11, 22, 33, 44), '0.75'),
            'only-first': model(A, '0.1'),
            'only-second': model(B, null)
        ]
        sum.provenance() == UsageProvenance.REPORTED
    }

    // Scenario: executor/infrastructure-retry / A try without a cost leaves the summed cost absent
    def "FR12: a model priced in one try and unpriced in the other sums its tokens and carries no cost"() {
        expect:
        UsageFold.sameRequest(reported(1L, ['m': model(A, first)]), reported(1L, ['m': model(B, second)])).byModel() ==
        ['m': model(new TokenUsage(11, 22, 33, 44), null)]

        where:
        first | second
        '0.25' | null
        null | '0.5'
    }

    // FR12, D14: REPORTED only when both tries are; an ABSENT sum holds no model, keeps time and tools
    def "FR12: a #which try left unreported makes the sum ABSENT, with no model"() {
        when:
        def sum = UsageFold.sameRequest(first, second)

        then:
        sum == absent(30L, [EDIT, READ])

        where:
        which | first | second
        'later' | reported(10L, ['m': model(A, '0.25')], [EDIT]) | absent(20L, [READ])
        'earlier' | absent(10L, [EDIT]) | reported(20L, ['m': model(A, '0.25')], [READ])
        'both' | absent(10L, [EDIT]) | absent(20L, [READ])
    }
}
