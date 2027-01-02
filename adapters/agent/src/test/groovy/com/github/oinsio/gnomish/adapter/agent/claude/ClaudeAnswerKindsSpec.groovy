package com.github.oinsio.gnomish.adapter.agent.claude

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.adapter.agent.runner.DialectAnswer
import com.github.oinsio.gnomish.executorcontract.ExecutorRequest
import com.github.oinsio.gnomish.executorcontract.WireDocument
import com.github.oinsio.gnomish.executorcontract.WireSchemas
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * Design D15 of add-signal-transitions: the reply schemas of the Claude dialect spell their outcomes in
 * words of their own, and share no declaration with the contract's answer kinds. This spec walks every
 * outcome the schemas offer, converts one reply of each, and holds the kinds that come out equal to
 * the kinds the contract publishes. {@code AnswerKindSchemaIdentitySpec} holds those to the enum, so a
 * kind added to the contract fails here until the dialect can answer with it.
 */
class ClaudeAnswerKindsSpec extends Specification {

    static final ObjectMapper JSON = new ObjectMapper()

    /** One reply per role and outcome; a verdict has no outcome field. */
    static final Map<ExecutorRequest, Map<String, String>> REPLIES = [
        (ClaudeDialectAnswerSpec.VERDICT): ['': '{"passed":true,"findings":[]}'],
        (ClaudeDialectAnswerSpec.DECISION): [
            choice: '{"outcome":"choice","chosen":"left","ranking":[],"rationale":""}',
            cannot_decide: '{"outcome":"cannot_decide","chosen":"left","ranking":[],"rationale":"x"}'
        ],
        (ClaudeSignalSchemaSpec.request(['approved'])): [
            done: '{"outcome":"done","question":"","options":[],"signal":[],"findings":[]}',
            decision_request: '{"outcome":"decision_request","question":"q","options":["a","b"],"signal":[],"findings":[]}',
            signal: '{"outcome":"signal","question":"","options":[],"signal":["approved"],"findings":[]}'
        ],
    ]

    def dialect = new ClaudeDialect('claude', UntrustedText.subprocess('2.1.0'), 'api.anthropic.com')

    def "D15: the replies of this spec are the outcomes the #request.role() schema offers"() {
        given:
        def argv = dialect.render(request).argv()
        def offered = JSON.readTree(argv[argv.indexOf('--json-schema') + 1]).at('/properties/outcome/enum')*.asText()

        expect:
        (offered ?: ['']) as Set == replies.keySet()

        where:
        request << REPLIES.keySet()
        replies = REPLIES[request]
    }

    def "D15: the kinds the Claude replies convert into are exactly the contract's answer kinds"() {
        given:
        def published = WireSchemas.document(WireDocument.ANSWER).at('/properties/kind/enum')*.asText()

        when:
        def answers = REPLIES.collectMany { request, replies ->
            replies.values().collect {
                dialect.answer(request, ClaudeDialectAnswerSpec.events(dialect, ClaudeDialectAnswerSpec.structured(it)))
            }
        }

        then:
        !published.isEmpty()
        answers.every { !(it instanceof DialectAnswer.Malformed) }
        answers.findAll { it instanceof DialectAnswer.Replied }
        .collect {
            (it as DialectAnswer.Replied).document().path('kind').asText()
        }.sort() == published.sort(false)
    }
}
