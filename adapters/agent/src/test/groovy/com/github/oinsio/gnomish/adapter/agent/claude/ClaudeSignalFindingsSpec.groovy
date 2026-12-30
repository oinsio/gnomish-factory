package com.github.oinsio.gnomish.adapter.agent.claude

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.adapter.agent.ReplyFindings
import com.github.oinsio.gnomish.adapter.agent.program.SignalFingerprintSpec
import com.github.oinsio.gnomish.adapter.agent.runner.DialectAnswer
import com.github.oinsio.gnomish.domain.engine.FindingFingerprint
import com.github.oinsio.gnomish.executorcontract.Answer
import com.github.oinsio.gnomish.executorcontract.AnswerReading
import com.github.oinsio.gnomish.executorcontract.ExecutorRequest
import com.github.oinsio.gnomish.executorcontract.SarifResult
import com.github.oinsio.gnomish.untrustedtext.Provenance
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * What a finding of a Claude signal carries (FR13, FR14 of add-signal-transitions; design D10): the
 * rule, the level and the place the agent names reach the SARIF result of the answer file, and come
 * out of the one answer reader unchanged, and the engine gets their fingerprint. A judge's finding stays a text.
 */
class ClaudeSignalFindingsSpec extends Specification {

    static final ObjectMapper JSON = new ObjectMapper()

    def dialect = new ClaudeDialect('claude', UntrustedText.subprocess('2.1.0'), 'api.anthropic.com')

    // Scenario: executor/claude-dialect / A signal reply's finding becomes a result with a rule and a place
    def "FR13: a finding with a rule, a level, a file and a symbol is written as one SARIF result that names them"() {
        when:
        def document = signalled(finding('missing-null-check', 'error', 'load may answer null', 'src/Foo.java', 'Foo.load'))

        then:
        document.path('kind').asText() == 'signal'
        document.path('name').asText() == 'needs-revision'
        document.at('/findings/runs/0/results') == JSON.readTree('''[{
            "ruleId": "missing-null-check", "level": "error", "message": {"text": "load may answer null"},
            "locations": [{
                "physicalLocation": {"artifactLocation": {"uri": "src/Foo.java"}},
                "logicalLocations": [{"fullyQualifiedName": "Foo.load"}]}]}]''')
    }

    // Scenario: executor/claude-dialect / A finding that names no place carries the rule alone
    def "FR13: a finding whose file and symbol are #empty carries its rule and its level, and no location"() {
        when:
        def document = signalled(finding('no-changelog', 'note', 'the changelog says nothing', place, place))

        then:
        document.at('/findings/runs/0/results') == JSON.readTree(
                '[{"ruleId":"no-changelog","level":"note","message":{"text":"the changelog says nothing"}}]')

        where:
        empty | place
        'empty' | ''
        'blank' | ' '
    }

    def "FR13: a finding that names only #what is written with that half of the location"() {
        when:
        def document = signalled(finding('r', 'error', 'm', file, symbol))

        then:
        document.at('/findings/runs/0/results/0/locations') == JSON.readTree(locations)

        where:
        what | file | symbol || locations
        'a file' | 'build.gradle' | '' || '[{"physicalLocation":{"artifactLocation":{"uri":"build.gradle"}}}]'
        'a symbol' | '' | 'Foo.load' || '[{"logicalLocations":[{"fullyQualifiedName":"Foo.load"}]}]'
    }

    def "FR14: a finding's level is the one the agent gave it, so a stage run by Claude can block"() {
        when:
        def results = results(signalled(['error', 'warning', 'note'].collect {
            finding('r', it, 'm', '', '')
        }.join(',')))

        then:
        results*.level()*.wire() == ['error', 'warning', 'note']
    }

    // Scenario: executor/claude-dialect / A finding repeated by a Claude stage gets one fingerprint
    def "FR13: two rounds that word one defect differently give one fingerprint, the one of its rule, file and symbol"() {
        when: 'each reply goes the way of a round: the dialect writes the answer, the engine reads its results'
        def rounds = [
            'load may answer null',
            'the null of load is not handled'
        ].collect {
            SignalFingerprintSpec.findings(signalled(finding('missing-null-check', 'error', it, 'src/Foo.java', 'Foo.load')))[0]
        }

        then:
        rounds*.finding()*.message().toSet().size() == 2
        rounds*.fingerprint().toSet() == [
            FindingFingerprint.of(Optional.of('missing-null-check'), Optional.of('src/Foo.java'), Optional.of('Foo.load'))
        ] as Set
        rounds[0].fingerprint().isPresent()
    }

    def "NFR-S1: every text of a finding is the agent's word"() {
        when:
        def result = ReplyFindings.ofSignal(JSON.readTree('{"findings":[' + finding('r', 'error', 'm', 'f', 's') + ']}'))[0]

        then:
        [
            result.ruleId(),
            result.message(),
            result.uri(),
            result.symbol().orElseThrow()
        ]*.provenance().toSet() == [Provenance.AGENT] as Set
    }

    def "FR13: a finding with #what is a malformed answer"() {
        when:
        def answer = reply(ClaudeDialectAnswerSpec.SIGNALLING, signal(written))

        then:
        answer instanceof DialectAnswer.Malformed
        (answer as DialectAnswer.Malformed).reason().forLog().contains('findings')

        where:
        what | written
        'no field but a text' | '"load may answer null"'
        'a blank rule' | finding(' ', 'error', 'm', '', '')
        'a blank message' | finding('r', 'error', ' ', '', '')
        'the level of a judge that passed' | finding('r', 'none', 'm', '', '')
        'an unknown level' | finding('r', 'fatal', 'm', '', '')
        'no symbol field' | '{"rule":"r","level":"error","message":"m","file":""}'
        'no level field' | '{"rule":"r","message":"m","file":"","symbol":""}'
        'a field of its own' | '{"rule":"r","level":"error","message":"m","file":"","symbol":"","line":3}'
    }

    def "FR13: a level the schema would refuse is no finding this conversion guesses about"() {
        when:
        ReplyFindings.ofSignal(JSON.readTree('{"findings":[' + finding('r', 'fatal', 'm', '', '') + ']}'))

        then:
        def refused = thrown(IllegalStateException)
        refused.message.contains('no SARIF level')
    }

    def "FR13: a judge's finding stays a text, with the verdict's level, no rule and no place"() {
        when:
        def answer = reply(ClaudeDialectAnswerSpec.VERDICT, '{"passed":false,"findings":["no tests"]}')

        then:
        (answer as DialectAnswer.Replied).document().at('/sarif/runs/0/results') ==
                JSON.readTree('[{"level":"error","message":{"text":"no tests"}}]')
    }

    private JsonNode signalled(String findings) {
        (reply(ClaudeDialectAnswerSpec.SIGNALLING, signal(findings)) as DialectAnswer.Replied).document()
    }

    private DialectAnswer reply(ExecutorRequest request, String written) {
        dialect.answer(request, ClaudeDialectAnswerSpec.events(dialect, ClaudeDialectAnswerSpec.structured(written)))
    }

    private static List<SarifResult> results(JsonNode document) {
        def reading = Answer.read(document, { String text ->
            UntrustedText.agent(text)
        })
        ((reading as AnswerReading.Parsed).answer() as Answer.Signal).findings()[0].results()
    }

    private static String signal(String findings) {
        '{"outcome":"signal","question":"","options":[],"signal":["needs-revision"],"findings":[' + findings + ']}'
    }

    /** One finding as the agent writes it in its reply. */
    static String finding(String rule, String level, String message, String file, String symbol) {
        JSON.writeValueAsString([rule: rule, level: level, message: message, file: file, symbol: symbol])
    }
}
