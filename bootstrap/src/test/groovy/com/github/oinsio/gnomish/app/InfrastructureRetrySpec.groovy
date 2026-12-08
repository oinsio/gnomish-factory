package com.github.oinsio.gnomish.app

import static com.github.oinsio.gnomish.app.ScriptedIssuedRequest.completed
import static com.github.oinsio.gnomish.app.ScriptedIssuedRequest.infrastructure
import static com.github.oinsio.gnomish.app.ScriptedIssuedRequest.usage

import com.github.oinsio.gnomish.domain.engine.fake.BudgetedVirtualSleeper
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.Sleeper
import com.github.oinsio.gnomish.executorcontract.ExecutorResult
import com.github.oinsio.gnomish.executorcontract.FailureClass
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.pendingkey.PendingKey
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import spock.lang.Specification

/**
 * FR12, NFR-R2 of add-decision-arbiter (design D14): the policy of the one owner of issuing an
 * executor request again. Only {@code failed/infrastructure} with the reason {@code environment} is
 * issued again, at most twice, after 2 s and then 10 s on virtual time; every other result is issued
 * once and returned unchanged. A throw propagates, an interrupt ends the waits, and the owner with no
 * retry issues every request once. What a retried request reports is {@code InfrastructureRetryReportSpec}'s.
 */
class InfrastructureRetrySpec extends Specification {

    final VirtualClock clock = new VirtualClock()
    final BudgetedVirtualSleeper sleeper = new BudgetedVirtualSleeper(clock)
    final InfrastructureRetry retry = new InfrastructureRetry(VirtualTimeEquipment.on(clock, sleeper))

    def "FR12: a result #outcome is issued once and returned unchanged"() {
        given:
        def request = new ScriptedIssuedRequest([result])

        when:
        def retried = retry.issue(request)

        then:
        request.issued == 1
        sleeper.slept.isEmpty()
        retried.result().is(result)
        retried.earlierUsage() == []

        where:
        outcome | result
        'without a result (no-result)' | infrastructure(InfrastructureReason.NO_RESULT, 'no answer')
        'past its deadline' | infrastructure(InfrastructureReason.DEADLINE, 'expired')
        'refused' | infrastructure(InfrastructureReason.REFUSED, 'self-check failed')
        'without a reason' | infrastructure(null, 'down')
        'completed' | completed()
        'failed/quality' | new ExecutorResult(Status.FAILED, FailureClass.QUALITY, null, UntrustedText.agent('red'), null, usage(1), [])
        'failed/limit' | new ExecutorResult(Status.FAILED, FailureClass.LIMIT, null, UntrustedText.agent('bound'), null, usage(1), [])
        'pending' | new ExecutorResult(Status.PENDING, null, new PendingKey('k'), null, null, usage(1), [])
    }

    def "FR12: a throw from the #ordinal try propagates and is not retried"() {
        given:
        def failure = new IllegalStateException('wiring')
        def request = new ScriptedIssuedRequest(answers.collect {
            it == 'throw' ? {
                throw failure
            } : it
        })

        when:
        retry.issue(request)

        then:
        def thrown = thrown(IllegalStateException)
        thrown.is(failure)
        request.issued == answers.size()
        sleeper.slept.size() == answers.size() - 1

        where:
        ordinal | answers
        'first' | ['throw']
        'second' | [
            infrastructure(InfrastructureReason.ENVIRONMENT, 'x'),
            'throw'
        ]
    }

    def "FR12: an interrupt during a wait returns the last result with no further try, the flag kept"() {
        given:
        def interrupting = { Duration wait ->
            Thread.currentThread().interrupt()
        } as Sleeper
        def owner = new InfrastructureRetry(VirtualTimeEquipment.waitingOn(interrupting))
        def first = infrastructure(InfrastructureReason.ENVIRONMENT, 'guard down')
        def request = new ScriptedIssuedRequest([first, completed()])

        when:
        def retried = owner.issue(request)
        def flagged = Thread.interrupted()

        then:
        flagged
        request.issued == 1
        retried.result().is(first)
        retried.earlierUsage() == []
    }

    def "FR12: the owner with no retry issues an environment failure once"() {
        given:
        def first = infrastructure(InfrastructureReason.ENVIRONMENT, 'guard down')
        def request = new ScriptedIssuedRequest([first, completed()])

        when:
        def retried = InfrastructureRetry.once().issue(request)

        then:
        request.issued == 1
        retried.result().is(first)
    }

    def "D14: the waits are 2 s and then 10 s"() {
        expect:
        InfrastructureRetry.WAITS == [
            Duration.ofSeconds(2),
            Duration.ofSeconds(10)
        ]
    }
}
