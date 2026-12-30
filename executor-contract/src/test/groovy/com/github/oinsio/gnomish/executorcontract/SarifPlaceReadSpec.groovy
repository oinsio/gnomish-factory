package com.github.oinsio.gnomish.executorcontract

import static com.github.oinsio.gnomish.executorcontract.WireJson.t

import spock.lang.Specification

/**
 * FR13 of add-signal-transitions (design D10 as amended during task 8.1): which SARIF properties a
 * result's rule and symbol are read from, and how the symbol is written. A property of a wrong type
 * that the contract did not read before is ignored, never malformed, so a log that read well before
 * still does.
 */
class SarifPlaceReadSpec extends Specification {

    private static String signal(String result) {
        '{"kind":"signal","name":"needs-revision","findings":{"version":"2.1.0","runs":[{"tool":{"driver":' +
                '{"name":"review"}},"results":[' + result + ']}]}}'
    }

    private static SarifResult read(String properties) {
        def answer = (WireJson.answer(WireJson.readTree(signal('{"message":{"text":"m"}' + properties + '}'))) as AnswerReading.Parsed)
                .answer() as Answer.Signal
        answer.findings()[0].results()[0]
    }

    def "FR13: the rule of #properties is #rule"() {
        expect:
        read(properties).ruleId() == (rule == null ? null : t(rule))

        where:
        properties || rule
        ',"ruleId":"r"' || 'r'
        ',"ruleId":"CA5350/md5"' || 'CA5350/md5'
        ',"rule":{"id":"r"}' || 'r'
        ',"ruleId":"r","rule":{"id":"other"}' || 'r'
        ',"ruleId":" ","rule":{"id":"r"}' || 'r'
        ',"ruleId":" "' || null
        ',"rule":{"id":" "}' || null
        ',"rule":{"id":7}' || null
        ',"rule":{"index":0}' || null
        '' || null
    }

    def "FR13: the symbol of the locations #locations is #symbol"() {
        expect:
        read(',"locations":' + locations).symbol() == Optional.ofNullable(symbol).map {
            t(it)
        }

        where:
        locations || symbol
        '[{"logicalLocations":[{"fullyQualifiedName":"Foo.load"}]}]' || 'Foo.load'
        '[{"logicalLocations":[{"fullyQualifiedName":"Foo.load","name":"load"}]}]' || 'Foo.load'
        '[{"logicalLocations":[{"name":"load"}]}]' || 'load'
        '[{"logicalLocations":[{"fullyQualifiedName":" ","name":"load"}]}]' || 'load'
        '[{"logicalLocations":[{"fullyQualifiedName":7,"name":"load"}]}]' || 'load'
        '[{"logicalLocations":[{"name":" "}]}]' || null
        '[{"logicalLocations":[{"kind":"function"},{"fullyQualifiedName":"Bar.load"}]}]' || null
        '[{"physicalLocation":{}},{"logicalLocations":[{"fullyQualifiedName":"Bar.load"}]}]' || null
        '[]' || null
    }

    def "FR13: a symbol is written as the fully qualified name of the first logical location, beside the file when there is one"() {
        given:
        def answer = new Answer.Signal(t('needs-revision'), [
            new SarifRun(t('review'), [
                new SarifResult(t('r'), SarifLevel.ERROR, t('m'), uri == null ? null : t(uri), null, Optional.of(t('Foo.load')), null)
            ], null)
        ])

        expect:
        ExecutorContractJson.answerTree(answer).at('/findings/runs/0/results/0/locations') == WireJson.readTree(locations)

        where:
        uri || locations
        null || '[{"logicalLocations":[{"fullyQualifiedName":"Foo.load"}]}]'
        'src/Foo.java' || '[{"physicalLocation":{"artifactLocation":{"uri":"src/Foo.java"}},"logicalLocations":[{"fullyQualifiedName":"Foo.load"}]}]'
    }

    def "FR13: the answer schema declares each property a rule and a place are read from"() {
        given:
        def written = WireJson.readTree(signal('{"message":{"text":"m"},"ruleId":"r","rule":{"id":"r"},"locations":[{' +
                '"physicalLocation":{"artifactLocation":{"uri":"src/Foo.java"},"region":{"startLine":3}},' +
                '"logicalLocations":[{"fullyQualifiedName":"Foo.load","name":"load"}]}]}'))

        expect:
        SchemaDeclaredFields.undeclared(WireDocument.ANSWER, written).isEmpty()
        WireSchemas.judge(WireDocument.ANSWER, written.toString()).isEmpty()

        and: 'the walk does reach into a location, so a property the schema forgot would be named'
        SchemaDeclaredFields.undeclared(WireDocument.ANSWER,
                WireJson.readTree(signal('{"message":{"text":"m"},"locations":[{"logicalLocations":[{"kind":"function"}]}]}'))) ==
                [
                    '$.findings.runs[0].results[0].locations[0].logicalLocations[0].kind'
                ]
    }

    def "FR13: the description of a signal's findings states what is not read"() {
        given:
        def stated = WireSchemas.document(WireDocument.ANSWER).at('/$defs/signal/properties/findings/description').asText()

        expect:
        [
            'uriBaseId',
            'index',
            'partialFingerprints',
            'locations after the first',
            'level'
        ].every { stated.contains(it) }
    }
}
