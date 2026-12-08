package com.github.oinsio.gnomish.adapter.agent.fake

import com.fasterxml.jackson.databind.ObjectMapper
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * Task 2.2, FR15, M2, D11 of add-agent-executor: covers the scripted scenario
 * library the fake agent binary ships with — plain round, decision-file
 * write, subagent events, judge verdict, garbage output, premature death —
 * asserting the harness plays each one back faithfully through a real
 * subprocess. These specs exercise the fake/harness mechanics themselves;
 * there is no CLI adapter yet to test against (that lands in groups 6–7),
 * which will parse this same stdout through the stream-json parser (group 3).
 */
class FakeAgentScenarioLibrarySpec extends Specification {

    @TempDir
    Path workDir

    // FR1, D2: a clean round emits init → tool_use/tool_result → final
    // message → a result event with modelUsage, and exits 0.
    def "plain-round emits a full clean round and writes its workspace file"() {
        given:
        def invocation = new FakeAgentInvocation(scenario: 'plain-round', workingDirectory: workDir)

        when:
        def result = invocation.run()

        then: 'a clean exit with the expected event shape'
        result.exitCode() == 0
        result.stdoutLines().size() == 5
        result.stdoutLines()[0].contains('"subtype":"init"')
        result.stdoutLines().any { it.contains('tool_use') }
        result.stdoutLines().last().contains('"type":"result"')
        result.stdoutLines().last().contains('modelUsage')

        and: 'the scripted workspace file is written into the cwd'
        Files.readString(workDir.resolve('output.txt')).trim() == 'done'
    }

    // FR3, D1: decision file present -> the adapter (once built) will map this
    // to DecisionNeeded; here we assert the fake actually writes it when wired.
    def "decision-needed writes a well-formed decision file when GNOMISH_ANSWER_FILE is wired"() {
        given:
        Path decisionFile = workDir.resolve('decision.json')
        def invocation = new FakeAgentInvocation(
                scenario: 'decision-needed', workingDirectory: workDir, answerFilePath: decisionFile)

        when:
        def result = invocation.run()

        then:
        result.exitCode() == 0
        Files.isRegularFile(decisionFile)
        Files.readString(decisionFile).contains('"question": "Refactor or patch?"')
    }

    // NFR-O2, D1: garbage decision content is still written verbatim — the
    // one answer read (not the fake) refuses it (FR21 of extract-agent-round-runner).
    def "decision-garbage writes unparseable content verbatim"() {
        given:
        Path decisionFile = workDir.resolve('decision.json')
        def invocation = new FakeAgentInvocation(
                scenario: 'decision-garbage', workingDirectory: workDir, answerFilePath: decisionFile)

        when:
        def result = invocation.run()

        then:
        result.exitCode() == 0
        Files.readString(decisionFile).contains('not json at all')
    }

    // NFR-R3, D1: no decision file is written when the caller never wires
    // $GNOMISH_ANSWER_FILE — mirrors "no signal means Completed".
    def "decision-needed writes nothing when no decision file path is wired"() {
        given:
        def invocation = new FakeAgentInvocation(scenario: 'decision-needed', workingDirectory: workDir)

        when:
        def result = invocation.run()

        then:
        result.exitCode() == 0
        Files.list(workDir).toList().isEmpty()
    }

    // FR6, D3: nested tool_use/tool_result events carry parent_tool_use_id so
    // a future parser can filter subagent internals from the top-level trace.
    def "subagent-round marks nested events with a parent tool-use id"() {
        given:
        def invocation = new FakeAgentInvocation(scenario: 'subagent-round', workingDirectory: workDir)

        when:
        def result = invocation.run()

        then:
        result.exitCode() == 0
        def nested = result.stdoutLines().findAll {
            it.contains('parent_tool_use_id')
        }
        nested.size() == 3
        def topLevelToolUse = result.stdoutLines().findAll {
            it.contains('"type":"tool_use"') && !it.contains('parent_tool_use_id')
        }
        topLevelToolUse.size() == 1
    }

    // FR8, D5: a clean, unfenced verdict in the final message.
    def "judge-verdict-pass carries a clean JSON verdict in the result event"() {
        given:
        def invocation = new FakeAgentInvocation(scenario: 'judge-verdict-pass', workingDirectory: workDir)

        when:
        def result = invocation.run()

        then:
        result.exitCode() == 0
        result.stdoutLines().last().contains('passed\\": true')
    }

    // FR8, D5: a fenced verdict the adapter must strip fences from.
    def "judge-verdict-fail-fenced wraps the verdict in a markdown fence"() {
        given:
        def invocation = new FakeAgentInvocation(scenario: 'judge-verdict-fail-fenced', workingDirectory: workDir)

        when:
        def result = invocation.run()

        then:
        result.exitCode() == 0
        result.stdoutLines().last().contains('```json')
        result.stdoutLines().last().contains('passed\\": false')
    }

    // FR8, NFR-R1: no parseable verdict anywhere in the final message.
    def "judge-verdict-garbage carries no structured verdict"() {
        given:
        def invocation = new FakeAgentInvocation(scenario: 'judge-verdict-garbage', workingDirectory: workDir)

        when:
        def result = invocation.run()

        then:
        result.exitCode() == 0
        !result.stdoutLines().last().contains('"passed"')
    }

    // FR4, D3: unknown/broken lines mixed with valid stream-json — tolerant
    // parsing (group 3) must ignore what it cannot read without failing the round.
    def "garbage-output mixes broken and unknown lines with valid events"() {
        given:
        def invocation = new FakeAgentInvocation(scenario: 'garbage-output', workingDirectory: workDir)

        when:
        def result = invocation.run()

        then:
        result.exitCode() == 1
        result.stdoutLines().any { it.contains('"subtype":"init"') }
        result.stdoutLines().any { !it.startsWith('{') }
        result.stdoutLines().any { it.contains('totally_unknown_event_type') }
    }

    // FR4, NFR-R1: the stream never emits a result event at all — an
    // infrastructure failure once a real parser is wired.
    def "missing-result-event never emits a result event"() {
        given:
        def invocation = new FakeAgentInvocation(scenario: 'missing-result-event', workingDirectory: workDir)

        when:
        def result = invocation.run()

        then:
        result.exitCode() == 0
        !result.stdoutLines().any { it.contains('"type":"result"') }
    }

    // FR6, D3: an orphaned tool_use with no matching tool_result and a
    // non-zero exit — the process died mid-round.
    def "premature-death exits non-zero after an orphaned tool_use"() {
        given:
        def invocation = new FakeAgentInvocation(scenario: 'premature-death', workingDirectory: workDir)

        when:
        def result = invocation.run()

        then:
        result.exitCode() == 137
        result.stdoutLines().any { it.contains('tool_use') }
        !result.stdoutLines().any { it.contains('tool_result') }
        !result.stdoutLines().any { it.contains('"type":"result"') }
    }

    // FR1, FR2, D1 of add-subscription-limit-gate: the provider-hold library — a rejected
    // rate-limit event (or a billing error category) and a result line of subtype success flagged
    // as an error, exit 0, played back faithfully for the dialect (group 3) to read.
    def "#scenario plays back its provider-hold stream"() {
        given:
        def invocation = new FakeAgentInvocation(scenario: scenario, workingDirectory: workDir)

        when:
        def result = invocation.run()
        def lines = result.stdoutLines().collect {
            new ObjectMapper().readValue(it, Map)
        }
        def rateLimit = lines.find { it.type == 'rate_limit_event' }
        def assistant = lines.find { it.type == 'assistant' }
        def last = lines.last()

        then: 'the CLI exits 0 and ends with a success-subtyped result flagged as an error'
        result.exitCode() == 0
        lines.first().subtype == 'init'
        last.type == 'result'
        last.subtype == 'success'
        last.is_error == true
        last.containsKey('result') == hasResultText

        and: 'the rate-limit event, when present, is rejected with the scripted type and reset'
        (rateLimit == null) == (limitType == null)
        rateLimit == null || rateLimit.rate_limit_info.status == 'rejected'
        rateLimit == null || rateLimit.rate_limit_info.rateLimitType == limitType
        rateLimit == null || (rateLimit.rate_limit_info.resetsAt as Long) == resetsAt

        and: 'the synthetic assistant line carries the top-level error category'
        assistant.message.model == '<synthetic>'
        assistant.error == errorCategory

        where:
        scenario | limitType | resetsAt | errorCategory | hasResultText
        'quota-all-models' | 'five_hour' | 1796990400L | 'rate_limit' | true
        'quota-no-result-text' | 'five_hour' | 1796990400L | 'rate_limit' | false
        'quota-family' | 'seven_day_opus' | 1797465600L | 'rate_limit' | true
        'quota-no-reset' | 'five_hour' | null | 'rate_limit' | true
        'credit-billing' | null | null | 'billing_error' | true
        'error-flagged-success' | null | null | 'server_error' | true
    }

    // FR1, FR2 of add-subscription-limit-gate: a held first attempt, then a clean round in the
    // same cwd — the stand-in for a task resumed after its provider limit reset.
    def "quota-then-plain plays a quota hold first and plain-round on the next invocation"() {
        when:
        def first = new FakeAgentInvocation(scenario: 'quota-then-plain', workingDirectory: workDir).run()
        def second = new FakeAgentInvocation(scenario: 'quota-then-plain', workingDirectory: workDir).run()

        then:
        first.exitCode() == 0
        first.stdoutLines().any {
            it.contains('"type":"rate_limit_event"') && it.contains('"rejected"')
        }
        first.stdoutLines().last().contains('"is_error":true')

        and:
        second.exitCode() == 0
        !second.stdoutLines().any { it.contains('rate_limit_event') }
        second.stdoutLines().last().contains('"type":"result"')
        !second.stdoutLines().last().contains('is_error')
        Files.readString(workDir.resolve('output.txt')).trim() == 'done'
    }
}
