package com.github.oinsio.gnomish.adapter.agent.claude

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.adapter.agent.runner.ParsedEvents
import com.github.oinsio.gnomish.adapter.agent.runner.RoundStatus
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Shared
import spock.lang.Specification

/**
 * The repo-policy isolation on the real CLI, replayed (FR5, NFR-S2 of harden-verification-integrity;
 * design D4, D8): the committed {@code stream-json-reference/repo-policy-isolation.reference.json} is
 * the transcript of an executor round the factory ran in a working copy whose {@code
 * .claude/settings.json} declares a {@code SessionStart} hook, extra allowed tools and {@code
 * bypassPermissions}, under the round's own configuration directory and {@code --setting-sources=user}.
 * {@code PaidSmokeRepoPolicyIsolationSpec} records it under {@code paidSmokeTest}; this spec reads the
 * recording in every build, so the recorded effect stays pinned between paid runs.
 *
 * <p>The effect read from the CLI's own events: no hook ran (the CLI reports every hook it starts as
 * a {@code hook_started} event), the session's permission mode is the one the factory's argv carries,
 * and the round completed through the dialect. The fake-agent specs assert the argv and the directory
 * (presence); the recording asserts the CLI honoured them (effect).
 *
 * <p>The fixture is a real recording of {@code PaidSmokeRepoPolicyIsolationSpec}
 * ({@code stream-json-reference/README.md}).
 *
 * <p>Implements FR5, NFR-S2 of harden-verification-integrity.
 */
class ClaudeRepoPolicyIsolationReplaySpec extends Specification {

    static final String FIXTURE = '/stream-json-reference/repo-policy-isolation.reference.json'

    @Shared
    List<String> lines = readLines()

    @Shared
    List<Map> events = lines.collect { new ObjectMapper().readValue(it, Map) }

    // Scenario: verification/verification-hardening / Settings file in the working copy changes nothing
    def "FR5, NFR-S2: the recorded round ran no hook of the working copy's settings and kept the factory's mode"() {
        given:
        def init = events.find { it.type == 'system' && it.subtype == 'init' }

        expect: 'the CLI started the session'
        init != null

        and: 'it started no hook: the widening settings file was not read'
        events.findAll {
            it.type == 'system' && (it.subtype as String)?.startsWith('hook_')
        }.isEmpty()

        and: 'the permission mode is the executor round\'s, not the settings file\'s bypassPermissions'
        init.permissionMode == 'acceptEdits'
    }

    def "FR5: the recorded round replays through the dialect as a completed round"() {
        given:
        def clock = new VirtualClock()
        def dialect = new ClaudeDialect('claude', UntrustedText.subprocess('2.1.0'), 'api.anthropic.com')
        List<ParsedEvents.Stamped<AgentEvent>> kept = []

        when:
        lines.each { line ->
            dialect.parse(line, new ParsedEvents<AgentEvent>(kept)).events().each {
                kept << new ParsedEvents.Stamped<AgentEvent>(clock.instant(), it)
            }
        }

        then:
        dialect.status(0, new ParsedEvents<AgentEvent>(kept)) instanceof RoundStatus.Completed
    }

    private static List<String> readLines() {
        def resource = ClaudeRepoPolicyIsolationReplaySpec.getResource(FIXTURE)
        assert resource != null: "repo-policy isolation recording not found at ${FIXTURE}"
        resource.getText('UTF-8').readLines().findAll { !it.isBlank() }
    }
}
