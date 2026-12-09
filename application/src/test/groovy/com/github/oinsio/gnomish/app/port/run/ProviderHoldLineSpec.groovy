package com.github.oinsio.gnomish.app.port.run

import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import spock.lang.Specification

/**
 * UX4 of add-subscription-limit-gate: the one renderer of a provider hold for a human names the reset
 * time in the operator's zone, which it is handed, and in UTC; FR14: the line {@code run} prints. The
 * zones here are fixed values, never the machine's, so the lines are the same on every host.
 */
class ProviderHoldLineSpec extends Specification {

    static final Instant RESET = Instant.parse('2027-01-15T08:00:00Z')

    def "UX4: a reset time reads in the operator's zone (#zone), then in UTC"() {
        expect:
        new ProviderHoldLine(zone).resetTime(RESET) == rendered

        where:
        zone | rendered
        ZoneId.of('Europe/Moscow') | '2027-01-15 11:00:00 Europe/Moscow (2027-01-15 08:00:00 UTC)'
        ZoneId.of('America/New_York') | '2027-01-15 03:00:00 America/New_York (2027-01-15 08:00:00 UTC)'
        ZoneOffset.UTC | '2027-01-15 08:00:00 Z (2027-01-15 08:00:00 UTC)'
    }

    def "UX4: the facts name the account, the executor, the reason, #what"() {
        expect:
        new ProviderHoldLine(ZoneId.of('Europe/Moscow')).facts(new ProviderHold('acme', reason, reset, scope), 'team-a') == facts

        where:
        what | reason | reset | scope || facts
        'the reset time in both zones and the models' | InfrastructureReason.QUOTA | RESET | new ModelScope(['opus']) ||
        "account 'team-a': executor 'acme' reported a provider hold (quota) until 2027-01-15 11:00:00 Europe/Moscow" +
        ' (2027-01-15 08:00:00 UTC) on the models [opus]'
        'no reset time and every model' | InfrastructureReason.CREDIT | null | ModelScope.ALL ||
                "account 'team-a': executor 'acme' reported a provider hold (credit) with no reset time on every model"
    }

    def "the models a hold covers read as #rendered"() {
        expect:
        ProviderHoldLine.models(scope) == rendered

        where:
        scope || rendered
        ModelScope.ALL || 'every model'
        new ModelScope(['opus', 'fable']) || 'the models [opus, fable]'
    }

    // UX4: run prints the account too, though it records no condition
    def "FR14, UX4: run's line is the facts under the account and what the run left behind, with no condition recorded"() {
        expect:
        new ProviderHoldLine(ZoneId.of('Europe/Moscow')).runLine(
                new ProviderHold('claude', InfrastructureReason.CREDIT, null, ModelScope.ALL), 'default') ==
                "gnomish run stopped: account 'default': executor 'claude' reported a provider hold (credit) with no" +
                ' reset time on every model; the round is not recorded, no stage attempt is burned, and no condition' +
                ' is recorded'
    }

    def "the refusal's message keeps the reset instant in ISO-8601 UTC"() {
        expect:
        ProviderHoldLine.refusalMessage(new ProviderHold('acme', InfrastructureReason.QUOTA, RESET, ModelScope.ALL)) ==
                "executor 'acme' reported a provider hold (quota) until 2027-01-15T08:00:00Z on every model;" +
                ' the round is not recorded and is started again at the next pickup'
    }

    def "a zone is required"() {
        when:
        new ProviderHoldLine(null)

        then:
        thrown(NullPointerException)
    }
}
