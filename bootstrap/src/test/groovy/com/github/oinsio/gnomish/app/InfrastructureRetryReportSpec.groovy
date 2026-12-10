package com.github.oinsio.gnomish.app

import static com.github.oinsio.gnomish.app.ScriptedIssuedRequest.completed
import static com.github.oinsio.gnomish.app.ScriptedIssuedRequest.infrastructure
import static com.github.oinsio.gnomish.app.ScriptedIssuedRequest.usage

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.domain.engine.fake.BudgetedVirtualSleeper
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.executorcontract.ExecutorResult
import com.github.oinsio.gnomish.executorcontract.FailureClass
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.executorcontract.ProviderHold
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.pendingkey.PendingKey
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.Provenance
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import spock.lang.Specification

/**
 * FR12, NFR-O2 of add-decision-arbiter (design D14): what a request the owner issued again reports —
 * the last result, the earlier tries' denials before its own, its reason headed by the count (the token
 * is the mapping's prefix, never the owner's), the earlier tries' usage beside it unsummed — and the one INFO line each retry writes.
 */
class InfrastructureRetryReportSpec extends Specification {

    final VirtualClock clock = new VirtualClock()
    final BudgetedVirtualSleeper sleeper = new BudgetedVirtualSleeper(clock)
    final InfrastructureRetry retry = new InfrastructureRetry(VirtualTimeEquipment.on(clock, sleeper))

    def "FR12, NFR-O2: a third environment failure is returned, its reason counting three tries before the last failure, the token left to the mapping"() {
        given:
        def request = new ScriptedIssuedRequest([
            infrastructure(InfrastructureReason.ENVIRONMENT, 'guard down', 1, 'first'),
            infrastructure(InfrastructureReason.ENVIRONMENT, 'box gone', 2, 'second'),
            infrastructure(InfrastructureReason.ENVIRONMENT, 'runtime refused', 3, 'third')
        ])

        when:
        def retried = retry.issue(request)

        then: 'three tries, after the two waits, and no fourth'
        request.issued == 3
        sleeper.slept == [
            Duration.ofSeconds(2),
            Duration.ofSeconds(10)
        ]

        and: 'the last failure, counted, its class and reason kept'
        retried.result().status() == Status.FAILED
        retried.result().failureClass() == FailureClass.INFRASTRUCTURE
        retried.result().infrastructureReason() == InfrastructureReason.ENVIRONMENT
        retried.result().reason().raw() == 'after 3 tries: runtime refused'
        retried.result().reason().provenance() == Provenance.CONTAINER

        and: 'every try is accounted: the denials in order, the earlier usage unsummed beside the last'
        retried.result().denials()*.message()*.raw() == ['first', 'second', 'third']
        retried.result().usage() == usage(3)
        retried.earlierUsage() == [usage(1), usage(2)]
    }

    def "FR12: a request whose retry completes returns the completed result, the earlier denials first"() {
        given:
        def request = new ScriptedIssuedRequest([
            infrastructure(InfrastructureReason.ENVIRONMENT, 'guard down', 4, 'early'),
            completed()
        ])

        when:
        def retried = retry.issue(request)

        then:
        request.issued == 2
        sleeper.slept == [Duration.ofSeconds(2)]
        retried.result().status() == Status.COMPLETED
        retried.result().reason() == null
        retried.result().denials()*.message()*.raw() == ['early', 'last']
        retried.earlierUsage() == [usage(4)]
    }

    def "FR12: a retry that ends #outcome is returned with its reason headed by the count"() {
        given:
        def request = new ScriptedIssuedRequest([
            infrastructure(InfrastructureReason.ENVIRONMENT, 'guard down'),
            last
        ])

        when:
        def retried = retry.issue(request)

        then:
        request.issued == 2
        retried.result().reason()?.raw() == reason
        retried.result().pendingKey() == last.pendingKey()
        retried.result().infrastructureReason() == last.infrastructureReason()
        // FR3 of add-subscription-limit-gate: the hold's time and scope survive the copy.
        retried.result().providerHold() == last.providerHold()

        where:
        outcome | last || reason
        'no-result' | infrastructure(InfrastructureReason.NO_RESULT, 'no answer file') || 'after 2 tries: no answer file'
        'with no reason' | infrastructure(null, 'down') || 'after 2 tries: down'
        'with no reason text' | infrastructure(InfrastructureReason.NO_RESULT, null) || 'after 2 tries: the last try gave no reason'
        'a provider hold' | new ExecutorResult(Status.FAILED, FailureClass.INFRASTRUCTURE, null, UntrustedText.agent('weekly limit'), null, usage(1), [], null, null, null, InfrastructureReason.QUOTA, new ProviderHold(1_800_000_000L, ['opus'])) || 'after 2 tries: weekly limit'
        'quality' | new ExecutorResult(Status.FAILED, FailureClass.QUALITY, null, UntrustedText.agent('red'), null, usage(1), []) || 'after 2 tries: red'
        'pending' | new ExecutorResult(Status.PENDING, null, new PendingKey('k'), UntrustedText.agent('queued'), null, usage(1), []) || 'queued'
    }

    def "FR12: the factory words of a reason with no text are its own provenance"() {
        when:
        def retried = retry.issue(new ScriptedIssuedRequest([
            infrastructure(InfrastructureReason.ENVIRONMENT, 'x'),
            infrastructure(InfrastructureReason.NO_RESULT, null)
        ]))

        then:
        retried.result().reason().provenance() == Provenance.FACTORY
    }

    // NFR-O2, D14: one INFO line per retry, no catalog code — a recovered transient is not the operator plane.
    def "NFR-O2: each retry writes one INFO line naming the executor, the role, the reason, the try and the wait"() {
        given:
        def logs = LogCaptureSupport.attach(InfrastructureRetry, Level.DEBUG)
        def request = new ScriptedIssuedRequest([
            infrastructure(InfrastructureReason.ENVIRONMENT, 'a'),
            infrastructure(InfrastructureReason.ENVIRONMENT, 'b'),
            completed()
        ])

        when:
        retry.issue(request)

        then:
        logs.list*.level == [Level.INFO, Level.INFO]
        logs.list*.argumentArray*.toList() == [
            [
                'verdict',
                'acme',
                'environment',
                2,
                Duration.ofSeconds(2)
            ],
            [
                'verdict',
                'acme',
                'environment',
                3,
                Duration.ofSeconds(10)
            ]
        ]
        logs.list.every { !it.formattedMessage.startsWith('[GF') }

        cleanup:
        logs.detach()
    }
}
