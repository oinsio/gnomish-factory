package com.github.oinsio.gnomish.executorcontract

import static com.github.oinsio.gnomish.executorcontract.WireJson.t

import com.github.oinsio.gnomish.pendingkey.PendingKey
import spock.lang.Specification

/**
 * FR11 of add-decision-arbiter (design D13): a {@code failed/infrastructure} result may carry its
 * infrastructure reason. Read from a result file, the field never fails the read: an unknown token,
 * a value that is no string and an executor's own {@code environment} read as no reason, and the
 * field is ignored on any other status or class. In process, the record refuses a reason anywhere
 * but on {@code failed/infrastructure}, and still builds one with none.
 */
class InfrastructureReasonReadSpec extends Specification {

    private static ExecutorResult read(String json) {
        WireJson.readValue(json, ExecutorResult)
    }

    private static String infrastructure(String member) {
        '{"status":"failed","failureClass":"infrastructure","reason":"r","usage":{"provenance":"ABSENT"},' + member + '}'
    }

    // Scenario: executor/wire-contract / A reason an executor may name survives its result file
    def "FR11, FR3: a result carrying the reason #reason, written as a result file, reads back with it"() {
        given:
        def written = new ExecutorResult(Status.FAILED, FailureClass.INFRASTRUCTURE, null, t('r'), null,
                Usage.absent(), [], null, null, null, reason, null)
        def json = WireJson.writeValueAsString(written)

        expect:
        WireJson.readTree(json).path('infrastructureReason').asText() == reason.wire()
        WireSchemas.judge(WireDocument.RESULT, json).isEmpty()
        read(json) == written

        where:
        reason << InfrastructureReason.values().findAll {
            it != InfrastructureReason.ENVIRONMENT
        }
    }

    // FR3 of add-subscription-limit-gate (design D2): the set above is computed, so pin that it
    // reaches the two provider holds an executor reports.
    def "FR3: every reason but environment survives an executor's file, the provider holds among them"() {
        expect:
        InfrastructureReason.values().findAll {
            it != InfrastructureReason.ENVIRONMENT
        } as Set == [
            InfrastructureReason.NO_RESULT,
            InfrastructureReason.DEADLINE,
            InfrastructureReason.REFUSED,
            InfrastructureReason.QUOTA,
            InfrastructureReason.CREDIT
        ] as Set
    }

    // Scenario: executor/wire-contract / An executor's own quota claim is kept
    def "FR3: an executor's own result file claiming #token reads with the reason #token"() {
        given:
        def json = infrastructure('"infrastructureReason":"' + token + '"')

        when:
        def result = read(json)

        then: 'the schema accepts the token, and the reading keeps it'
        WireSchemas.judge(WireDocument.RESULT, json).isEmpty()
        result.status() == Status.FAILED
        result.failureClass() == FailureClass.INFRASTRUCTURE
        result.reason() == t('r')
        result.infrastructureReason() == expected

        where:
        token | expected
        'quota' | InfrastructureReason.QUOTA
        'credit' | InfrastructureReason.CREDIT
    }

    // Scenario: executor/wire-contract / Unknown reason token reads as no reason
    def "FR11: a failed/infrastructure result with the reason #why reads without error as a result with no reason"() {
        when:
        def result = read(infrastructure(member))

        then:
        result.status() == Status.FAILED
        result.failureClass() == FailureClass.INFRASTRUCTURE
        result.reason() == t('r')
        result.infrastructureReason() == null

        where:
        why | member
        'token cosmic' | '"infrastructureReason":"cosmic"'
        'token in another case' | '"infrastructureReason":"DEADLINE"'
        'of a number' | '"infrastructureReason":7'
        'of JSON null' | '"infrastructureReason":null'
        'absent' | '"details":"d"'
    }

    // Scenario: executor/wire-contract / An executor's own environment claim reads as no reason
    def "FR11: an executor's own result file claiming environment reads as a result with no reason"() {
        given:
        def json = infrastructure('"infrastructureReason":"environment"')

        when:
        def result = read(json)

        then: 'the schema accepts the token, and the reading drops it'
        WireSchemas.judge(WireDocument.RESULT, json).isEmpty()
        result.failureClass() == FailureClass.INFRASTRUCTURE
        result.reason() == t('r')
        result.infrastructureReason() == null
    }

    def "FR11: a reason on a #status result is ignored, never a failure of the read"() {
        when:
        def result = read(json)

        then:
        result.status() == status
        result.failureClass() == failureClass
        result.infrastructureReason() == null
        result.reason() == t('r')

        where:
        status | failureClass | json
        Status.COMPLETED | null | '{"status":"completed","infrastructureReason":"deadline","reason":"r","usage":{"provenance":"ABSENT"}}'
        Status.FAILED | FailureClass.QUALITY | '{"status":"failed","failureClass":"quality","infrastructureReason":"refused","reason":"r","usage":{"provenance":"ABSENT"}}'
        Status.FAILED | FailureClass.LIMIT | '{"status":"failed","failureClass":"limit","infrastructureReason":"no-result","reason":"r","usage":{"provenance":"ABSENT"}}'
        Status.PENDING | null | '{"status":"pending","pendingKey":"k","infrastructureReason":"deadline","reason":"r","usage":{"provenance":"ABSENT"}}'
    }

    // Design D13 (task 4.3b): a failure the reading composes itself — the factory, not the executor,
    // names it — is no-result, whatever reason the unreadable document wrote.
    def "FR11: a failed/infrastructure the reading composes is no-result, the written reason ignored"() {
        expect:
        read('{"status":"done","infrastructureReason":"deadline","usage":{"provenance":"ABSENT"}}').with {
            failureClass() == FailureClass.INFRASTRUCTURE && infrastructureReason() == InfrastructureReason.NO_RESULT
        }
        read('{"status":"failed","failureClass":"oops","infrastructureReason":"environment","usage":{"provenance":"ABSENT"}}').with {
            failureClass() == FailureClass.INFRASTRUCTURE && infrastructureReason() == InfrastructureReason.NO_RESULT
        }
        read('{"status":"pending","usage":{"provenance":"ABSENT"}}').with {
            failureClass() == FailureClass.INFRASTRUCTURE && infrastructureReason() == InfrastructureReason.NO_RESULT
        }
    }

    def "FR11: the record refuses a reason on #why"() {
        when:
        new ExecutorResult(status, failureClass, key, null, null, Usage.absent(), [], null, null, null,
        InfrastructureReason.NO_RESULT, null)

        then:
        def refused = thrown(IllegalArgumentException)
        refused.message.contains('infrastructureReason')

        where:
        why | status | failureClass | key
        'completed' | Status.COMPLETED | null | null
        'failed/quality' | Status.FAILED | FailureClass.QUALITY | null
        'failed/limit' | Status.FAILED | FailureClass.LIMIT | null
        'pending' | Status.PENDING | null | new PendingKey('k')
    }

    def "FR11: the record builds failed/infrastructure with a reason or with none, and its copies keep it"() {
        given:
        def named = new ExecutorResult(Status.FAILED, FailureClass.INFRASTRUCTURE, null, t('r'), null,
                Usage.absent(), [], null, null, t('d'), InfrastructureReason.DEADLINE, null)
        def answer = WireJson.readTree('{"kind":"select","chosen":"a"}')

        expect:
        named.infrastructureReason() == InfrastructureReason.DEADLINE
        named.withUsage(Usage.knownZero()).infrastructureReason() == InfrastructureReason.DEADLINE
        named.withAnswer(answer).infrastructureReason() == InfrastructureReason.DEADLINE
        new ExecutorResult(Status.FAILED, FailureClass.INFRASTRUCTURE, null, t('r'), null, Usage.absent(), [],
        null, null, null).infrastructureReason() == null
        new ExecutorResult(Status.FAILED, FailureClass.INFRASTRUCTURE, null, t('r'), null, Usage.absent(), [])
        .infrastructureReason() == null
    }
}
