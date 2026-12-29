package com.github.oinsio.gnomish.adapter.agent.program

import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.ConsultOutcome
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.executorcontract.ExecutorResult
import com.github.oinsio.gnomish.executorcontract.FailureClass
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.executorcontract.Usage
import com.github.oinsio.gnomish.untrustedtext.Provenance
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR11 of add-decision-arbiter (design D13): the engine has no field for a failure's infrastructure
 * reason, so the two mappings from a contract result to the engine's — {@link ProgramResultMapping}
 * for a round, {@link ConsultResultMapping} for a consult — open the mapped reason with its token
 * ("environment: …"), the reason's own family kept; a result that carries no reason is mapped as
 * written.
 */
class InfrastructureReasonMappingSpec extends Specification {

    static final Stop.DecisionNeeded REQUEST =
    new Stop.DecisionNeeded(UntrustedText.agent('Which base?'), ConsultOptions.ofGnome([
        UntrustedText.agent('main'),
        UntrustedText.agent('dev')
    ]))

    private static ExecutorResult failed(String reason, InfrastructureReason named) {
        new ExecutorResult(Status.FAILED, FailureClass.INFRASTRUCTURE, null,
                reason == null ? null : UntrustedText.subprocess(reason), null, Usage.absent(), [], null, null, null, named, null)
    }

    private static UntrustedText round(ExecutorResult result) {
        (ProgramResultMapping.toEngine('acme', Role.VERDICT, new AttemptKey('T-1', 'build', 0), result, [], []).status()
        as ExecutionResult.Failed).reason()
    }

    private static UntrustedText consult(ExecutorResult result) {
        (ConsultResultMapping.toConsult('claude@built-in', REQUEST, result, [], []) as ConsultOutcome.CannotConsult).reason()
    }

    def "a round's and a consult's failure open with the #named token, the reason's family kept"() {
        when:
        def mapped = [
            round(failed('box gone', named)),
            consult(failed('box gone', named))
        ]

        then:
        mapped.every { it.raw() == named.wire() + ': box gone' }
        mapped.every { it.provenance() == Provenance.SUBPROCESS }

        where: 'every reason but the two provider holds, which leave both mappings as the run\'s refusal (ProviderHoldMappingSpec)'
        named << InfrastructureReason.values().findAll {
            it != InfrastructureReason.QUOTA && it != InfrastructureReason.CREDIT
        }
    }

    def "a failure the executor named no reason for is opened with the token too"() {
        expect:
        round(failed(null, InfrastructureReason.DEADLINE)).raw() ==
                "deadline: program executor 'acme' reported failed/infrastructure with no reason"
    }

    def "a failure with no infrastructure reason is mapped as written"() {
        expect:
        round(failed('box gone', null)).raw() == 'box gone'
        consult(failed('box gone', null)).raw() == 'box gone'
    }
}
