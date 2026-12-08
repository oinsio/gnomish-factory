package com.github.oinsio.gnomish.adapter.agent.claude

import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import spock.lang.Specification
import spock.lang.Unroll

/**
 * A round the CLI ends on a limit (FR4, D3 of add-agent-executor): its result line carries an
 * {@code error_*} subtype and, by the CLI's own wire contract, no {@code result} field — the final
 * text exists only on {@code success}. That line is still the round's result event, so the round
 * ends with a named subtype rather than as a missing-result infrastructure failure.
 *
 * <p>FR15 of fix-operator-blockers: a limit-ended result line is a result event with empty text
 * (design D12).
 */
class StreamJsonErrorResultSpec extends Specification {

    def clock = new VirtualClock()
    def parser = new StreamJsonParser(clock)
    def extractor = new AgentRoundResultExtractor()

    @Unroll
    // Scenario: executor/agent-executor / Limit-ended round carries its result event
    // Scenario: executor/agent-executor / Every error subtype keeps its result event
    def "FR4: an #subtype result line without a result field parses into a ResultEvent with empty text"() {
        given: 'a limit-ended result line, shaped as the CLI writes it'
        def line = '{"type":"result","subtype":"' + subtype + '","is_error":true,"num_turns":31,' +
                '"session_id":"sess-1","errors":["Reached maximum number of turns (30)"],' +
                '"usage":{"input_tokens":10,"output_tokens":5}}'

        when:
        def events = parser.parse(readerOf(line))

        then: 'the round has its result event, subtype verbatim, text empty'
        events.size() == 1
        def event = events[0].event() as AgentEvent.ResultEvent
        event.subtype() == subtype
        event.result().forLog() == ''
        event.usage() == [input_tokens: 10, output_tokens: 5]

        where:
        subtype << [
            'error_max_turns',
            'error_during_execution',
            'error_max_budget_usd'
        ]
    }

    // Scenario: executor/agent-executor / Limit-ended round carries its result event
    def "FR4: a round ended on the turn limit extracts a result and its usage"() {
        given: 'an init line and the turn-limit result line'
        def events = parser.parse(readerOf(
                        '{"type":"system","subtype":"init","session_id":"sess-1","model":"claude-x"}',
                        '{"type":"result","subtype":"error_max_turns","is_error":true,"session_id":"sess-1"}'))

        when:
        def result = ExtractedRound.of(extractor, events, events.last().readAt())

        then:
        noExceptionThrown()
        result.sessionId().forLog() == 'sess-1'
        result.result().forLog() == ''
    }

    // FR2 of add-subscription-limit-gate: the error flag alone makes a line the result event
    //     (StreamJsonProviderSignalsSpec), so the skipped line here carries none of the three.
    def "FR4: a result line with neither a result field, an error subtype nor the error flag is still skipped"() {
        expect:
        parser.parse(readerOf('{"type":"result","session_id":"sess-1"}')).isEmpty()
    }

    // FR2 of add-subscription-limit-gate: a flagged line with no subtype and no text is the result event
    def "FR2: a result line flagged as an error with neither a result field nor a subtype is the result event"() {
        when:
        def events = parser.parse(readerOf('{"type":"result","session_id":"sess-1","is_error":true}'))

        then:
        def event = events[0].event() as AgentEvent.ResultEvent
        event.isError()
        event.subtype() == null
        event.result().forLog() == ''
    }

    private static BufferedReader readerOf(String... lines) {
        new BufferedReader(new StringReader(lines.join('\n')))
    }
}
