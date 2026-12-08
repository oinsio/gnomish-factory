package com.github.oinsio.gnomish.adapter.agent.claude

import ch.qos.logback.classic.Level
import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import spock.lang.Specification
import spock.lang.Unroll

/**
 * The provider's typed signals read off one stream-json line (design D1 of
 * add-subscription-limit-gate): the rejected rate-limit event kept as an event of its own, every
 * other rate-limit event skipped at DEBUG, the reset instant read only as a whole epoch number, and
 * the error category and limit type read only as text.
 *
 * <p>FR1, FR2: the typed event is the one source of a hold; no time is read from text.
 */
class StreamJsonProviderSignalsSpec extends Specification {

    static final ObjectMapper JSON = new ObjectMapper()

    def parser = new StreamJsonParser(new VirtualClock())

    // FR1, D1: a rejected event becomes its own event with its epoch and its limit type
    def "FR1: a rejected rate-limit event is kept with its reset instant and limit type"() {
        when:
        def events = parse('{"type":"rate_limit_event","session_id":"s-1","rate_limit_info":' +
                '{"status":"rejected","resetsAt":1796990400,"rateLimitType":"seven_day_opus","overageStatus":"allowed"}}')

        then:
        events.size() == 1
        def event = events[0] as AgentEvent.RateLimitRejectedEvent
        event.sessionId().forLog() == 's-1'
        event.resetsAt() == 1796990400L
        event.rateLimitType().forLog() == 'seven_day_opus'
    }

    // FR1, D1: absent fields of a rejected event read as absent, the event is still kept
    def "FR1: a rejected rate-limit event with neither reset instant nor limit type is kept bare"() {
        when:
        def events = parse('{"type":"rate_limit_event","session_id":"s-1","rate_limit_info":{"status":"rejected"}}')

        then:
        def event = events[0] as AgentEvent.RateLimitRejectedEvent
        event.resetsAt() == null
        event.rateLimitType() == null
    }

    @Unroll
    // FR1, D1: only the event's own status rejects; every other event is skipped at DEBUG
    def "FR1: a rate-limit event whose #what is skipped at DEBUG"() {
        when:
        def capture = LogCaptureSupport.attach(StreamJsonEventMapper, Level.DEBUG)
        def events
        try {
            events = parse(line)
        } finally {
            capture.detach()
        }

        then:
        events.isEmpty()
        capture.list.any {
            it.level == Level.DEBUG && it.formattedMessage.contains('rate-limit event that rejected nothing')
        }

        where:
        what | line
        'status is allowed' | event('{"status":"allowed","resetsAt":1,"overageStatus":"rejected"}')
        'status is missing' | event('{"overageStatus":"rejected"}')
        'status is not text' | event('{"status":true}')
        'info is missing' | '{"type":"rate_limit_event","session_id":"s-1"}'
    }

    @Unroll
    // FR1: a reset instant is a whole epoch number in range, or nothing
    def "FR1: a resetsAt of #wire reads as #expected"() {
        expect:
        StreamJsonProviderSignals.epochSecondsOf(wire == null ? null : JSON.readTree(wire)) == expected

        where:
        wire | expected
        null | null
        '"1796990400"' | null
        '"resets 3pm"' | null
        'true' | null
        '1796990400' | 1796990400L
        '0' | 0L
        '-1' | null
        '1.5' | null
        '1.0' | 1L
        '1e3' | 1000L
        '1e30' | null
        '31556889864403199' | 31556889864403199L
        '31556889864403200' | null
    }

    @Unroll
    // D1: the error category and the limit type are text or absent
    def "D1: a node #wire reads as text #expected"() {
        expect:
        StreamJsonProviderSignals.textOf(wire == null ? null : JSON.readTree(wire))?.forLog() == expected

        where:
        wire | expected
        null | null
        '"rate_limit"' | 'rate_limit'
        '429' | null
        '{"type":"x"}' | null
    }

    @Unroll
    // FR1, FR2, D1: the top-level error category rides the line that carries it
    def "FR2: the top-level error category of #type line is kept"() {
        when:
        def event = parse(line)[0]

        then:
        event.errorCategory()?.forLog() == expected

        where:
        type | line | expected
        'assistant' | '{"type":"assistant","session_id":"s-1","message":{"content":[]},"error":"billing_error"}' | 'billing_error'
        'assistant' | '{"type":"assistant","session_id":"s-1","message":{"content":[]}}' | null
        'result' | '{"type":"result","subtype":"success","session_id":"s-1","result":"x","error":"rate_limit"}' | 'rate_limit'
        'result' | '{"type":"result","subtype":"success","session_id":"s-1","result":"x","error":{"code":1}}' | null
    }

    @Unroll
    // FR2: the result line keeps its error flag, and a flagged line is a result event without text
    def "FR2: a result line with is_error #flag and result #text keeps the flag #expected"() {
        when:
        def events = parse('{"type":"result","subtype":"success","session_id":"s-1"' + flag + text + '}')

        then:
        events.size() == 1
        def result = events[0] as AgentEvent.ResultEvent
        result.isError() == expected
        result.subtype() == 'success'

        where:
        flag | text | expected
        ',"is_error":true' | ',"result":"x"' | true
        ',"is_error":true' | '' | true
        ',"is_error":false' | ',"result":"x"' | false
        '' | ',"result":"x"' | false
    }

    // FR2: a success line with neither a text nor the error flag is still no result event
    def "FR2: an unflagged success line without a result text is still skipped"() {
        expect:
        parse('{"type":"result","subtype":"success","session_id":"s-1","is_error":false}').isEmpty()
    }

    private static String event(String info) {
        '{"type":"rate_limit_event","session_id":"s-1","rate_limit_info":' + info + '}'
    }

    private List<AgentEvent> parse(String... lines) {
        parser.parse(new BufferedReader(new StringReader(lines.join('\n')))).collect {
            it.event()
        }
    }
}
