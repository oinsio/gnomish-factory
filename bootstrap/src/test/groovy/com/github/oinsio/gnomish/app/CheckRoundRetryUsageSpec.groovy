package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.domain.engine.TokenUsage
import com.github.oinsio.gnomish.executorcontract.Usage
import com.github.oinsio.gnomish.executorcontract.UsageProvenance

/**
 * FR12 of add-decision-arbiter (design D14 as amended 2026-12-07): a check request issued again is
 * accounted as one — its usage the sum of every try through the usage fold's owner: a discarded try's
 * tokens kept, a try that never reached its executor costing nothing, a try that ran and reported
 * nothing leaving the request unreported, a model priced in one try only leaving its cost absent.
 */
class CheckRoundRetryUsageSpec extends CheckRoundRetrySpecBase {

    // Scenario: executor/infrastructure-retry / Usage of a discarded try is kept
    def "FR12: the usage of a discarded try is kept: the check's usage is the sum of both tries"() {
        when:
        def usage = round([
            environment(usage(3)),
            passing(usage(10))
        ]).execute(request()).usage()

        then:
        usage.provenance() == com.github.oinsio.gnomish.domain.engine.UsageProvenance.REPORTED
        usage.byModel()['m'].tokens() == new TokenUsage(13, 0, 0, 0)
    }

    // Scenario: executor/infrastructure-retry / A try that never reached its executor costs nothing
    def "FR12: a try that never reached its executor costs nothing: the usage is the retry's, reported"() {
        when:
        def usage = round([
            environment(Usage.knownZero()),
            passing(usage(10, 0.5G))
        ]).execute(request()).usage()

        then:
        usage.provenance() == com.github.oinsio.gnomish.domain.engine.UsageProvenance.REPORTED
        usage.byModel()['m'].tokens() == new TokenUsage(10, 0, 0, 0)
        usage.byModel()['m'].costUsd() == 0.5G
    }

    // Scenario: executor/infrastructure-retry / A try that ran unreported leaves the usage unreported
    def "FR12: a try that ran and reported nothing leaves the check's usage unreported, naming no model"() {
        when:
        def usage = round([
            environment(Usage.absent()),
            passing(usage(10))
        ]).execute(request()).usage()

        then:
        usage.provenance() == com.github.oinsio.gnomish.domain.engine.UsageProvenance.ABSENT
        usage.byModel().isEmpty()
    }

    // Scenario: executor/infrastructure-retry / A try without a cost leaves the summed cost absent
    def "FR12: two tries of one model, one priced and one not, count both tries' tokens and carry no cost"() {
        when:
        def usage = round([
            environment(usage(3, 0.25G)),
            passing(usage(10))
        ]).execute(request()).usage()

        then:
        usage.byModel()['m'].tokens() == new TokenUsage(13, 0, 0, 0)
        usage.byModel()['m'].costUsd() == null
    }
}
