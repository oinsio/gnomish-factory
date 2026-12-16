package com.github.oinsio.gnomish.status

import com.github.oinsio.gnomish.domain.engine.ExecutorRole
import com.github.oinsio.gnomish.domain.engine.ModelUsage
import com.github.oinsio.gnomish.domain.engine.TokenUsage
import com.github.oinsio.gnomish.domain.engine.UsageCost
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import spock.lang.Specification

/**
 * The one text form of a usage snapshot on the line planes (FR13, design D9 of
 * fix-untruthful-operator-reports): tokens by model as one compact entry per model, the word for
 * unreported usage, the rounds in the summary line's word, and the totals line the status text and
 * the usage text share.
 */
class UsageTextSpec extends Specification {

    private static final TokenUsage A = new TokenUsage(1, 2, 3, 4)

    // FR13: one entry per model, summed over the roles, in model-id order, in the compact form
    // Scenario: observability/status-report / Tokens by model read as one compact entry per model
    def "FR13: tokens render one in/out/cacheWrite/cacheRead entry per model, summed over the roles, in model-id order"() {
        given:
        def snapshot = new UsageSnapshot([(ExecutorRole.TRANSFORM): ['z': A, 'a': A], (ExecutorRole.VERDICT): ['a': A]],
        new UsageCost(BigDecimal.ZERO, [:], false), 2, null)

        expect:
        UsageText.tokens(snapshot) == '{a=2/4/6/8, z=1/2/3/4}'
        !UsageText.totals(snapshot).contains('TokenUsage[')
    }

    // FR13: "not measured" is never rendered as zeros
    // Scenario: observability/status-report / A task that reported nothing says so
    def "FR13: a snapshot with no tokens renders unreported"() {
        expect:
        UsageText.tokens(UsageSnapshot.EMPTY) == 'unreported'
        UsageText.roundsAndTokens(UsageSnapshot.EMPTY) == 'rounds=0, tokens=unreported'
    }

    // FR13, D9 as amended: one round's map reads in the same form as a snapshot, in model-id order
    def "FR13: one round's tokens by model render in the same compact form, unreported when empty"() {
        expect:
        UsageText.tokens(['z': new TokenUsage(5, 6, 7, 8), 'a': A]) == '{a=1/2/3/4, z=5/6/7/8}'
        UsageText.tokens([:] as Map<String, TokenUsage>) == 'unreported'
    }

    // FR13, D9 as amended again: one execution's usage reads the token form per model, then each
    //     model's own cost in UsageCostWords' dollars, or unpriced; nothing is summed
    def "FR13: one execution's usage by model renders the token form and each model's cost, unreported when empty"() {
        expect:
        UsageText.usage(['zeta-model': new ModelUsage(new TokenUsage(5, 6, 7, 8), null),
            'alpha-model': new ModelUsage(A, new BigDecimal('0.0123'))]) == '{alpha-model=1/2/3/4 $0.0123, zeta-model=5/6/7/8 unpriced}'
        UsageText.usage(['m': new ModelUsage(A, new BigDecimal('1.5'))]) == '{m=1/2/3/4 $1.50}'
        UsageText.usage([:] as Map<String, ModelUsage>) == 'unreported'
    }

    // FR13: the rounds and tokens of one scope, in the summary line's words
    def "FR13: rounds and tokens read rounds=N, tokens=…"() {
        given:
        def snapshot = new UsageSnapshot([(ExecutorRole.TRANSFORM): ['m': new TokenUsage(5, 6, 7, 8)]],
        new UsageCost(BigDecimal.ONE, [:], true), 4, null)

        expect:
        UsageText.roundsAndTokens(snapshot) == 'rounds=4, tokens={m=5/6/7/8}'
    }

    // FR13, UX4 of define-executor-contract: the totals line names the rounds and tokens in the
    //     summary's words, then the cost in UsageCostWords' words
    def "FR13: the totals line is the label, the rounds and tokens, then the cost in its own words"() {
        given:
        def complete = new UsageSnapshot([(ExecutorRole.TRANSFORM): ['m': new TokenUsage(1, 0, 0, 0)]],
        new UsageCost(new BigDecimal('1.5'), [:], true), 1, null)
        def incomplete = new UsageSnapshot([(ExecutorRole.VERDICT): ['j': A]],
        new UsageCost(new BigDecimal('0.25'), [(ExecutorRole.VERDICT): ['j': A]], false), 3, null)

        expect:
        UsageText.totals(complete) == 'Totals: rounds=1, tokens={m=1/0/0/0}; cost $1.50'
        UsageText.totals(incomplete) == 'Totals: rounds=3, tokens={j=1/2/3/4}; cost at least $0.2500; cost incomplete: 10 tokens unpriced'
    }
}
