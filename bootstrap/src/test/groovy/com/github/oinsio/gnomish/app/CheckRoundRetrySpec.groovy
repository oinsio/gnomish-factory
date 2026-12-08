package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.check.PendingAdoption
import com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.port.PendingTurn
import com.github.oinsio.gnomish.executorcontract.Executor
import com.github.oinsio.gnomish.executorcontract.ExecutorResult
import com.github.oinsio.gnomish.executorcontract.FailureClass
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.executorcontract.ProviderHold
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.pendingkey.PendingKey
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration

/**
 * FR12, NFR-O2 of add-decision-arbiter (design D14): a check round binds its executor once per try,
 * and hands its {@code start} to the run's retry owner, so a try whose box failed on its environment
 * is issued again in a new box, bound and released per try. A request with a pending turn is bound
 * once and never issued again; a result of any other reason is issued once.
 */
class CheckRoundRetrySpec extends CheckRoundRetrySpecBase {

    // Scenario: executor/infrastructure-retry / A check whose guard died passes in a second box
    def "FR12: a check whose first box failed on its environment passes in a second box, both bound and released"() {
        when:
        def result = round([environment(), passing()]).execute(request())

        then:
        result.status() instanceof ExecutionResult.Completed
        result.answer() instanceof ExecutionResult.VerdictReply
        bound == 2
        released == 2
        sleeper.slept == [Duration.ofSeconds(2)]
    }

    // Scenario: executor/infrastructure-retry / A third environment failure is returned
    def "FR12, NFR-O2: a check whose three tries fail on their environment is cannot-verify, its reason counting them"() {
        when:
        def result = round([
            environment(),
            environment(),
            environment(),
            passing()
        ]).execute(request())

        then:
        bound == 3
        released == 3
        def failed = result.status() as ExecutionResult.Failed
        failed.failureClass() == ExecutionResult.FailureClass.INFRASTRUCTURE
        failed.reason().raw().contains('environment: after 3 tries: the guard of box-1 is not running')
    }

    // Scenario: executor/infrastructure-retry / A failure without a result is not retried
    // Scenario: executor/infrastructure-retry / A failure without a reason is not retried
    def "FR12: a check whose request fails #outcome is issued once and is cannot-verify"() {
        when:
        def result = round([failure, passing()]).execute(request())

        then:
        bound == 1
        released == 1
        (result.status() as ExecutionResult.Failed).failureClass() == ExecutionResult.FailureClass.INFRASTRUCTURE

        where:
        outcome | failure
        'with no-result' | new ExecutorResult(Status.FAILED, FailureClass.INFRASTRUCTURE, null, UntrustedText.factory('no answer file'),
                null, usage(1), [], null, null, null, InfrastructureReason.NO_RESULT, null)
        'with no reason' | new ExecutorResult(Status.FAILED, FailureClass.INFRASTRUCTURE, null, UntrustedText.subprocess('down'),
                null, usage(1), [])
    }

    // Scenario: executor/infrastructure-retry / A failed poll is not retried
    def "FR12, NG7: a poll that fails on its environment binds once, polls once and starts nothing"() {
        given:
        def adoption = Mock(PendingAdoption)

        when:
        def result = round([environment(), passing()], adoption)
        .poll(request(), new PendingTurn(new PendingKey('run-1'), PendingTurn.Origin.RECORDED))

        then:
        bound == 1
        released == 1
        1 * adoption.adopt(_, new PendingKey('run-1'))
        (result.status() as ExecutionResult.Failed).failureClass() == ExecutionResult.FailureClass.INFRASTRUCTURE
        sleeper.slept.isEmpty()
    }

    // Scenario: executor/infrastructure-retry / A retry writes one operator line
    def "NFR-O2: a check's second try writes exactly one INFO line naming the executor, verdict, environment, try 2 and 2 s"() {
        given:
        def logs = LogCaptureSupport.attach(InfrastructureRetry, Level.DEBUG)

        when:
        round([environment(), passing()]).execute(request())

        then:
        logs.list.size() == 1
        logs.list[0].level == Level.INFO
        logs.list[0].argumentArray.toList() == [
            'verdict',
            CHECK.executorName(),
            'environment',
            2,
            Duration.ofSeconds(2)
        ]

        cleanup:
        logs.detach()
    }

    def "FR12: a round built over one bound executor issues its request once"() {
        given:
        def executor = Mock(Executor)

        when:
        def result = new CheckRound(executor, null, CHECK).execute(request())

        then:
        1 * executor.start(_) >> environment()
        (result.status() as ExecutionResult.Failed).failureClass() == ExecutionResult.FailureClass.INFRASTRUCTURE
    }

    // FR4, D3 of add-subscription-limit-gate: the check round takes a provider hold from the one mapping,
    //     after its box's release, and never issues it again
    def "FR4: a check whose executor answers a quota hold is released once, then leaves as the run's refusal"() {
        given:
        def held = new ExecutorResult(Status.FAILED, FailureClass.INFRASTRUCTURE, null, UntrustedText.agent('weekly limit'),
                null, usage(1), [], null, null, null, InfrastructureReason.QUOTA, new ProviderHold(1_800_000_000L, ['opus']))

        when:
        round([held]).execute(request())

        then:
        def refused = thrown(ProviderHoldRefusal)
        refused.reason() == InfrastructureReason.QUOTA
        bound == 1
        released == 1
        sleeper.slept.isEmpty()
    }
}
