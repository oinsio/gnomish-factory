package com.github.oinsio.gnomish.adapter.agent.claude

import com.github.oinsio.gnomish.adapter.agent.fake.FakeAgentScenarioReader
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import spock.lang.Specification
import spock.lang.Unroll

/**
 * The stream-json read over the committed fake-agent scenarios of a provider hold (task 1.1 of
 * add-subscription-limit-gate): each scenario's typed signals — the rejected rate-limit event, the
 * error category on the synthetic assistant line, the error flag on the result line — reach the
 * events the dialect will judge (task 3.2), and nothing is lost when the result line carries no
 * text.
 *
 * <p>FR1, FR2, D1 of add-subscription-limit-gate.
 */
class StreamJsonProviderSignalFixtureSpec extends Specification {

    def parser = new StreamJsonParser(new VirtualClock())

    @Unroll
    // FR1, FR2, D1: every hold scenario carries its typed signals through the parse
    def "FR1: the #scenario scenario yields its rejected event, category and flagged result"() {
        when:
        def events = parse(scenario)

        then: 'init, the rejected event, the synthetic assistant line and the result — in order'
        events*.getClass() == [
            AgentEvent.InitEvent,
            AgentEvent.RateLimitRejectedEvent,
            AgentEvent.AssistantEvent,
            AgentEvent.ResultEvent
        ]

        and: 'the rejected event carries the scenario\'s reset instant and limit type'
        def rejected = events[1] as AgentEvent.RateLimitRejectedEvent
        rejected.resetsAt() == resetsAt
        rejected.rateLimitType().forLog() == limitType

        and: 'the assistant line carries the rate-limit category'
        (events[2] as AgentEvent.AssistantEvent).errorCategory().forLog() == 'rate_limit'

        and: 'the result line keeps its error flag, with or without its text'
        def result = events[3] as AgentEvent.ResultEvent
        result.isError()
        result.subtype() == 'success'
        result.result().forLog() == text

        where:
        scenario | resetsAt | limitType | text
        'quota-all-models' | 1796990400L | 'five_hour' | 'You\'ve hit your limit · resets 1pm (Europe/Berlin)'
        'quota-no-result-text' | 1796990400L | 'five_hour' | ''
        'quota-family' | 1797465600L | 'seven_day_opus' | 'You\'ve hit your Opus limit · resets Dec 21, 1pm (Europe/Berlin)'
        'quota-no-reset' | null | 'five_hour' | 'You\'ve hit your limit'
        'quota-then-plain' | 1796990400L | 'five_hour' | 'You\'ve hit your limit · resets 1pm (Europe/Berlin)'
    }

    @Unroll
    // FR1, FR2, D1: with no rate-limit event, the category and the flag still reach the events
    def "FR2: the #scenario scenario yields no rejected event, category #category and a flagged result"() {
        when:
        def events = parse(scenario)

        then:
        events.every { !(it instanceof AgentEvent.RateLimitRejectedEvent) }
        events.findAll {
            it instanceof AgentEvent.AssistantEvent
        }*.errorCategory()*.forLog() == [category]
        def result = events.last() as AgentEvent.ResultEvent
        result.isError()
        result.errorCategory() == null

        where:
        scenario | category
        'credit-billing' | 'billing_error'
        'error-flagged-success' | 'server_error'
    }

    // FR2: an ordinary round's result line is not flagged and carries no category
    def "FR2: the plain-round scenario's result is unflagged and carries no category"() {
        when:
        def events = parse('plain-round')

        then:
        def result = events.last() as AgentEvent.ResultEvent
        !result.isError()
        result.errorCategory() == null
        events.findAll {
            it instanceof AgentEvent.AssistantEvent
        }.every {
            it.errorCategory() == null
        }
    }

    private List<AgentEvent> parse(String scenario) {
        parser.parse(FakeAgentScenarioReader.readerOf(scenario)).collect {
            it.event()
        }
    }
}
