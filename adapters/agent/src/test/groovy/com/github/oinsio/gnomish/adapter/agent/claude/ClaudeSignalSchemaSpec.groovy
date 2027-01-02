package com.github.oinsio.gnomish.adapter.agent.claude

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.adapter.agent.runner.DialectAnswer
import com.github.oinsio.gnomish.executorcontract.Answer
import com.github.oinsio.gnomish.executorcontract.AnswerReading
import com.github.oinsio.gnomish.executorcontract.Bounds
import com.github.oinsio.gnomish.executorcontract.ExecutorContractJson
import com.github.oinsio.gnomish.executorcontract.ExecutorRequest
import com.github.oinsio.gnomish.executorcontract.Policy
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.executorcontract.RoleInputs
import com.github.oinsio.gnomish.executorcontract.Workspace
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * How a Claude round gives a signal (FR5, NFR-S1 of add-signal-transitions; design D5, D23): the
 * {@code transform} reply schema offers the outcome {@code signal} with the names of the request as a
 * closed enumeration, and the reply becomes the contract's {@code signal} answer. A request that names
 * no signal gets the schema it got before signals existed.
 */
class ClaudeSignalSchemaSpec extends Specification {

    static final ObjectMapper JSON = new ObjectMapper()

    static final List<String> NAMES = ['needs-revision', 'approved']

    /** The transform reply schema as it was written before signals existed. */
    static final String BEFORE = '{"type":"object","additionalProperties":false,' +
    '"required":["outcome","question","options"],"properties":{' +
    '"outcome":{"type":"string","enum":["done","decision_request"]},' +
    '"question":{"type":"string"},"options":{"type":"array","items":{"type":"string"}}}}'

    /** The verdict reply schema as it was written before a signal's findings named a rule. */
    static final String VERDICT_BEFORE = '{"type":"object","additionalProperties":false,' +
    '"required":["passed","findings"],"properties":{"passed":{"type":"boolean"},' +
    '"findings":{"type":"array","items":{"type":"string","pattern":"\\\\S"}}}}'

    def dialect = new ClaudeDialect('claude', UntrustedText.subprocess('2.1.0'), 'api.anthropic.com')

    def "NFR-S1: the schema offers a signal whose name is one of exactly the request's names"() {
        when:
        def schema = JSON.readTree(schemaText(NAMES))

        then:
        schema.at('/properties/outcome/enum')*.asText() == [
            'done',
            'decision_request',
            'signal'
        ]
        schema.at('/properties/signal') == JSON.readTree(
                '{"type":"array","items":{"type":"string","enum":["needs-revision","approved"]}}')
        schema.at('/properties/findings') == JSON.readTree('''{"type":"array","items":{
            "type":"object","additionalProperties":false,
            "required":["rule","level","message","file","symbol"],
            "properties":{
                "rule":{"type":"string","pattern":"\\\\S"},
                "level":{"type":"string","enum":["error","warning","note"]},
                "message":{"type":"string","pattern":"\\\\S"},
                "file":{"type":"string"},
                "symbol":{"type":"string"}}}}''')

        and: 'what the schema held before is unchanged beside it, and every property is required'
        schema.at('/properties/question') == JSON.readTree(BEFORE).at('/properties/question')
        schema.at('/properties/options') == JSON.readTree(BEFORE).at('/properties/options')
        schema.path('required')*.asText() == schema.path('properties').fieldNames().toList()
        !schema.path('additionalProperties').asBoolean(true)
    }

    // Scenario: executor/claude-dialect / A request with no signal keeps its schema
    def "FR5, FR13: a request that names no signal, and a verdict request, get the schema they got before, byte for byte"() {
        expect:
        schemaText([]) == BEFORE
        schemaText(ClaudeDialectAnswerSpec.VERDICT) == VERDICT_BEFORE
    }

    def "FR5: a signal reply is the contract's signal answer, read back by the one answer reader"() {
        when:
        def answer = reply('{"outcome":"signal","question":"","options":[],"signal":["needs-revision"],"findings":' + findings + '}')

        then:
        answer instanceof DialectAnswer.Replied
        def document = (answer as DialectAnswer.Replied).document()
        document.has('findings') == !texts.isEmpty()

        and:
        def reading = Answer.read(document, { String text ->
            UntrustedText.agent(text)
        })
        def signal = (reading as AnswerReading.Parsed).answer() as Answer.Signal
        signal.name().raw() == 'needs-revision'
        signal.findings()*.tool()*.raw() == (texts.isEmpty() ? [] : ['claude'])
        signal.findings()*.results().flatten()*.message()*.raw() == texts

        where:
        findings || texts
        '[]' || []
        '[' + found('no test') + ',' + found('typo') + ']' || ['no test', 'typo']
    }

    def "FR5: #what is a malformed answer, never a round that is done"() {
        when:
        def answer = reply(written)

        then:
        answer instanceof DialectAnswer.Malformed
        (answer as DialectAnswer.Malformed).reason().forLog().contains(words)

        where:
        what | written || words
        'a name the request does not hold' | signal('["ship-it"]') || 'signal'
        'a name in another letter case' | signal('["Approved"]') || 'signal'
        'a signal with no name' | signal('[]') || 'names 0 signals'
        'a signal with two names' | signal('["needs-revision","approved"]') || 'names 2 signals'
        'a signal with a question' | signal('["approved"]', '"which?"') || 'also asks a question'
        'a signal with options' | signal('["approved"]', '""', '["a","b"]') || 'also asks a question'
        'a question with a signal' | full('decision_request', '"which?"', '["a","b"]', '["approved"]', '[]') || "the outcome 'decision_request' carries a signal"
        'a question with findings' | full('decision_request', '"which?"', '["a","b"]', '[]', '[' + found('x') + ']') || "the outcome 'decision_request' carries a signal"
        'a done round with a signal' | full('done', '""', '[]', '["approved"]', '[]') || "the outcome 'done' carries a signal"
        'a done round with findings' | full('done', '""', '[]', '[]', '[' + found('x') + ']') || "the outcome 'done' carries a signal"
        'a reply without the signal field' | '{"outcome":"signal","question":"","options":[],"findings":[]}' || 'signal'
        'a blank finding' | full('signal', '""', '[]', '["approved"]', '[' + found(' ') + ']') || 'findings'
        'more findings than the contract reads' | full('signal', '""', '[]', '["approved"]', '[' + ([found('x')] * 1001).join(',') + ']') || '1001 findings; at most 1000'
    }

    def "FR5: a signal with as many findings as the contract reads keeps them all"() {
        when:
        def answer = reply(full('signal', '""', '[]', '["approved"]', '[' + ([found('x')] * 1000).join(',') + ']'))

        then:
        (answer as DialectAnswer.Replied).document().findings.runs[0].results.size() == 1000
    }

    def "FR5: a done reply and a question of a stage with signals answer as they always did"() {
        expect:
        reply(full('done', '""', '[]', '[]', '[]')) instanceof DialectAnswer.NoReply
        (reply(full('decision_request', '"which db?"', '["pg","sqlite"]', '[]', '[]')) as DialectAnswer.Replied).document() ==
                JSON.readTree('{"kind":"decision-request","question":"which db?","options":["pg","sqlite"]}')
    }

    def "NFR-S1: a stage with no signal refuses a signal reply at the schema"() {
        when:
        def answer = dialect.answer(request([]), events(signal('["approved"]')))

        then:
        answer instanceof DialectAnswer.Malformed
    }

    private DialectAnswer reply(String written) {
        dialect.answer(request(NAMES), events(written))
    }

    private events(String written) {
        ClaudeDialectAnswerSpec.events(dialect, ClaudeDialectAnswerSpec.structured(written))
    }

    private String schemaText(List<String> signals) {
        schemaText(request(signals))
    }

    private String schemaText(ExecutorRequest request) {
        def argv = dialect.render(request).argv()
        argv[argv.indexOf('--json-schema') + 1]
    }

    private static String found(String message) {
        ClaudeSignalFindingsSpec.finding('r', 'error', message, '', '')
    }

    private static String signal(String names, String question = '""', String options = '[]') {
        full('signal', question, options, names, '[]')
    }

    private static String full(String outcome, String question, String options, String signal, String findings) {
        '{"outcome":"' + outcome + '","question":' + question + ',"options":' + options + ',"signal":' + signal + ',"findings":' + findings + '}'
    }

    static ExecutorRequest request(List<String> signals) {
        new ExecutorRequest(Role.TRANSFORM, new Workspace('.'), new Policy.WorkspaceWrite(),
                RoleInputs.transform('review', signals), ExecutorContractJson.settingsTree([:]), Bounds.none(), [], null)
    }
}
