package com.github.oinsio.gnomish.executorcontract

import static com.github.oinsio.gnomish.executorcontract.WireJson.t

import spock.lang.Specification

/**
 * FR3 of add-subscription-limit-gate (design D2): a {@code quota} or {@code credit} result may carry
 * the instant its hold ends ({@code resumeAt}, epoch seconds) and the model families it covers
 * ({@code modelScope}). Read from a result file the two fields never fail the read: beside another
 * reason they are ignored, and an unusable value reads as absent.
 */
class ProviderHoldReadSpec extends Specification {

    private static ExecutorResult read(String json) {
        WireJson.readValue(json, ExecutorResult)
    }

    private static String failed(String reason, String members) {
        '{"status":"failed","failureClass":"infrastructure","reason":"r","usage":{"provenance":"ABSENT"},' +
                '"infrastructureReason":"' + reason + '"' + (members ? ',' + members : '') + '}'
    }

    private static ExecutorResult held(InfrastructureReason reason, ProviderHold hold) {
        new ExecutorResult(Status.FAILED, FailureClass.INFRASTRUCTURE, null, t('r'), null, Usage.absent(), [],
        null, null, null, reason, hold)
    }

    // Scenario: executor/wire-contract / Time and scope survive the wire
    def "FR3: a #reason result with a resumeAt and a scope of one family, written and read back, carries both"() {
        given:
        def written = held(reason, new ProviderHold(1_800_000_000L, ['opus']))
        def json = WireJson.writeValueAsString(written)

        expect: 'the two facts are top-level fields the schema accepts and declares'
        WireJson.readTree(json).path('resumeAt').asLong() == 1_800_000_000L
        WireJson.readTree(json).path('modelScope').collect {
            it.asText()
        } == ['opus']
        WireSchemas.judge(WireDocument.RESULT, json).isEmpty()
        SchemaDeclaredFields.undeclared(WireDocument.RESULT, WireJson.valueToTree(written)).isEmpty()

        and: 'the read result carries the same instant and the same scope'
        read(json) == written
        read(json).providerHold().resumeAt() == 1_800_000_000L
        read(json).providerHold().modelScope() == ['opus']

        where:
        reason << [
            InfrastructureReason.QUOTA,
            InfrastructureReason.CREDIT
        ]
    }

    def "FR3: a hold with only #what writes only that field and reads back the same"() {
        given:
        def written = held(InfrastructureReason.QUOTA, hold)
        def json = WireJson.writeValueAsString(written)

        expect:
        WireJson.readTree(json).has('resumeAt') == (hold.resumeAt() != null)
        WireJson.readTree(json).has('modelScope') == !hold.modelScope().isEmpty()
        WireSchemas.judge(WireDocument.RESULT, json).isEmpty()
        read(json) == written

        where:
        what | hold
        'a time' | new ProviderHold(0L, [])
        'a scope' | new ProviderHold(null, ['opus', 'claude.sonnet_5-x'])
    }

    // Scenario: executor/wire-contract / A hold without a time is read without one
    def "FR3: a credit result with #what reads as a provider hold with no reset instant"() {
        when:
        def result = read(failed('credit', members))

        then:
        result.infrastructureReason() == InfrastructureReason.CREDIT
        result.providerHold()?.resumeAt() == null
        result.providerHold() == expected

        where:
        what | members | expected
        'neither field' | '' | null
        'only a scope' | '"modelScope":["opus"]' | new ProviderHold(null, ['opus'])
        'a JSON null time' | '"resumeAt":null' | null
    }

    // Scenario: executor/wire-contract / An unusable time is read as absent
    def "FR3: a quota result whose resumeAt is #why reads as a provider hold with no reset instant"() {
        when:
        def result = read(failed('quota', '"resumeAt":' + value + ',"modelScope":["opus"]'))

        then: 'the read never fails, and the scope beside the unusable time is kept'
        result.status() == Status.FAILED
        result.failureClass() == FailureClass.INFRASTRUCTURE
        result.infrastructureReason() == InfrastructureReason.QUOTA
        result.providerHold() == new ProviderHold(null, ['opus'])

        where:
        why | value
        'negative' | '-1'
        'a string' | '"1800000000"'
        'a fraction' | '1.5'
        'a boolean' | 'true'
        'an object' | '{}'
        'past the last instant' | '31556889864403200'
        'past a long' | '99999999999999999999'
    }

    def "FR3: a resumeAt of #value is a whole number and reads as #expected"() {
        expect:
        read(failed('quota', '"resumeAt":' + value)).providerHold().resumeAt() == expected

        where:
        value | expected
        '0' | 0L
        '1.0' | 1L
        '1e3' | 1000L
        '31556889864403199' | ProviderHold.MAX_RESUME_AT_SECONDS
    }

    // A scope the reader cannot trust whole reads as absent, which covers every model: a hold read
    // too wide stops a round it need not have, a hold read too narrow runs one the provider refuses.
    def "FR3: a quota result whose modelScope is #why reads with no scope, so the hold covers every model"() {
        when:
        def result = read(failed('quota', '"resumeAt":5,"modelScope":' + value))

        then:
        result.providerHold() == new ProviderHold(5L, [])

        where:
        why | value
        'empty' | '[]'
        'not an array' | '"opus"'
        'holding a number' | '["opus",7]'
        'holding a blank word' | '["opus",""]'
        'holding a word with a space' | '["opus","claude opus"]'
        'holding a word with a control character' | '["opus","op\\u001bus"]'
        'holding a word over 64 characters' | '["' + 'a' * 65 + '"]'
        'holding a word that starts with a dash' | '["-opus"]'
        'JSON null' | 'null'
    }

    // Scenario: executor/wire-contract / The fields are ignored beside another reason
    def "FR3: a result with the reason #reason carrying a resumeAt and a modelScope is read with neither"() {
        when:
        def result = read(json)

        then:
        result.providerHold() == null
        result.reason() == t('r')

        where:
        reason | json
        'deadline' | failed('deadline', '"resumeAt":1800000000,"modelScope":["opus"]')
        'environment' | failed('environment', '"resumeAt":1800000000,"modelScope":["opus"]')
        'an unknown one' | failed('cosmic', '"resumeAt":1800000000,"modelScope":["opus"]')
        'none, on completed' | '{"status":"completed","reason":"r","usage":{"provenance":"ABSENT"},"resumeAt":1800000000,"modelScope":["opus"]}'
        'quota, on failed/quality' | '{"status":"failed","failureClass":"quality","infrastructureReason":"quota","reason":"r","usage":{"provenance":"ABSENT"},"resumeAt":1800000000,"modelScope":["opus"]}'
    }

    def "FR3: the record refuses a provider hold beside #why"() {
        when:
        new ExecutorResult(Status.FAILED, FailureClass.INFRASTRUCTURE, null, null, null, Usage.absent(), [],
        null, null, null, reason, new ProviderHold(5L, []))

        then:
        def refused = thrown(IllegalArgumentException)
        refused.message.contains('providerHold')

        where:
        why | reason
        'no reason' | null
        'deadline' | InfrastructureReason.DEADLINE
        'no-result' | InfrastructureReason.NO_RESULT
    }

    def "FR3: a hold refuses #why"() {
        when:
        new ProviderHold(resumeAt, scope)

        then:
        def refused = thrown(IllegalArgumentException)
        refused.message.contains(field)

        where:
        why | resumeAt | scope | field
        'neither a time nor a scope' | null | [] | 'resumeAt or a modelScope'
        'a negative time' | -1L | [] | 'resumeAt'
        'a time past the last instant' | ProviderHold.MAX_RESUME_AT_SECONDS + 1 | [] | 'resumeAt'
        'a blank family' | null | [''] | 'modelScope'
        'a family with a space' | null | ['a b'] | 'modelScope'
    }

    def "FR3: the copies of a result keep its hold"() {
        given:
        def hold = new ProviderHold(7L, ['opus'])
        def result = held(InfrastructureReason.QUOTA, hold)

        expect:
        result.withUsage(Usage.knownZero()).providerHold() == hold
        result.withAnswer(WireJson.readTree('{"kind":"select","chosen":"a"}')).providerHold() == hold
        held(InfrastructureReason.QUOTA, null).providerHold() == null
    }

    def "FR3: a hold's scope is a copy, never the caller's list"() {
        given:
        def families = ['opus']
        def hold = new ProviderHold(null, families)

        when:
        families << 'sonnet'

        then:
        hold.modelScope() == ['opus']
    }

    def "FR3: the schema states the same bounds the record and the reading judge by"() {
        given:
        def properties = WireSchemas.document(WireDocument.RESULT).path('properties')

        expect:
        properties.path('resumeAt').path('minimum').asLong() == 0L
        properties.path('resumeAt').path('maximum').asLong() == ProviderHold.MAX_RESUME_AT_SECONDS
        properties.path('modelScope').path('items').path('pattern').asText() == '^' + ProviderHold.FAMILY_PATTERN + '$'
    }
}
