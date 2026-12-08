package com.github.oinsio.gnomish.app.conformance

import static com.github.oinsio.gnomish.app.conformance.KitSubjectDouble.*

import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.executorcontract.ProviderHold
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.executorcontract.WireDocument
import spock.lang.Specification

/**
 * FR3 of add-subscription-limit-gate (design D2): how the kit's quota-hold case judges a start's
 * answer under the hold settings — a schema breach first, then the reason {@code quota}, then a
 * {@code resumeAt} and a non-empty {@code modelScope} as the factory reads them.
 */
class QuotaHoldCaseSpec extends Specification {

    // FR3: a quota hold the factory reads whole passes
    def "FR3: a quota hold with a resumeAt and a scope passes"() {
        expect:
        QuotaHoldCase.judge(held(InfrastructureReason.QUOTA, new ProviderHold(0L, ['opus'])), []) == new CaseVerdict.Passed()
    }

    // FR3: a breach fails the case first, whatever the factory's lenient reader made of the document
    def "FR3: a breach of the result schema fails the case with its detail, although the hold reads whole"() {
        given:
        def breach = breach(WireDocument.RESULT)

        expect:
        QuotaHoldCase.judge(held(InfrastructureReason.QUOTA, new ProviderHold(1L, ['opus'])), [breach]) ==
        new CaseVerdict.Failed(breach.detail())
    }

    // FR3: an answer that is no quota hold fails, naming what was answered
    def "FR3: #answered fails naming it"() {
        expect:
        QuotaHoldCase.judge(answer, []) == new CaseVerdict.Failed(
        "a start under the hold settings answered ${answered} instead of failed/infrastructure with the reason quota".toString())

        where:
        answer || answered
        held(InfrastructureReason.CREDIT, new ProviderHold(1L, ['opus'])) || 'failed/infrastructure: held with the reason credit'
        failed('down') || 'failed/infrastructure: down with no reason'
        KitSubjectDouble.result(Status.COMPLETED) || 'completed with no reason'
    }

    // FR3: a quota hold missing a fact the factory needs fails, naming the fact
    def "FR3: a quota hold #missing fails naming it"() {
        expect:
        QuotaHoldCase.judge(held(InfrastructureReason.QUOTA, hold), []) == new CaseVerdict.Failed(detail)

        where:
        missing | hold || detail
        'with no detail' | null || 'reported a quota hold with no resumeAt the factory can read'
        'with a scope only' | new ProviderHold(null, ['opus']) || 'reported a quota hold with no resumeAt the factory can read'
        'with a time only' | new ProviderHold(1L, []) || 'reported a quota hold with no modelScope the factory can read'
    }
}
