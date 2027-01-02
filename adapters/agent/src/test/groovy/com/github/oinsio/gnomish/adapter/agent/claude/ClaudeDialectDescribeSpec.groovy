package com.github.oinsio.gnomish.adapter.agent.claude

import com.github.oinsio.gnomish.executorcontract.Capability
import com.github.oinsio.gnomish.executorcontract.Describe
import com.github.oinsio.gnomish.executorcontract.EnforcementLevel
import com.github.oinsio.gnomish.executorcontract.ExecutorContractJson
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.executorcontract.WireDocument
import com.github.oinsio.gnomish.executorcontract.WireSchemas
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.sandbox.ChildEnvValues
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * FR3, FR7, NFR-S1 of extract-agent-round-runner (task 2.3): what the Claude dialect's describe
 * declares — its roles, capabilities and enforcement level; its credentials, egress host and
 * configuration isolation; and its settings schema — for a run whose allowlist resolves the base URL
 * or does not.
 */
class ClaudeDialectDescribeSpec extends Specification {

    def "FR3: describe states the three roles, the capabilities, the tool gate and the version"() {
        when:
        def describe = over([:])

        then:
        describe.protocolVersion() == Describe.SPOKEN_PROTOCOL_VERSION
        describe.roles() == [
            Role.TRANSFORM,
            Role.VERDICT,
            Role.DECISION
        ]
        describe.capabilities() == [
            Capability.STREAMS_PROGRESS,
            Capability.CANCEL,
            Capability.SIGNALS
        ]
        !describe.capabilities().contains(Capability.POLL)
        describe.enforcementLevel() == EnforcementLevel.TOOL_GATE
        describe.reportsUsage()
        !describe.checkIdIsPinnedPath()
        describe.version().forLog() == '2.1.0'
    }

    // Scenario: executor/claude-dialect / Describe declares that Claude can give a signal
    def "FR5 of add-signal-transitions: describe declares the capability signals"() {
        expect:
        over([:]).capabilities().contains(Capability.SIGNALS)
    }

    // Scenario: executor/claude-dialect / Describe names the credentials, the egress host and the config isolation
    def "FR7, NFR-S1: describe names the credentials, the base URL's host and the config isolation"() {
        when:
        def describe = over([ANTHROPIC_BASE_URL: 'https://gateway.example.com/anthropic'])

        then:
        describe.credentials() as Set == [
            'ANTHROPIC_API_KEY',
            'CLAUDE_CODE_OAUTH_TOKEN',
            'ANTHROPIC_AUTH_TOKEN',
            'ANTHROPIC_BASE_URL',
            'ANTHROPIC_MODEL'
        ] as Set
        describe.credentials().size() == 5
        describe.egress() == ['gateway.example.com']
        describe.configDirVariable() == 'CLAUDE_CONFIG_DIR'
        describe.policyDisablingFlags() == ['--setting-sources=user']
    }

    // FR5, D4 of harden-verification-integrity: --strict-mcp-config is the policy compilation's, which
    //     renders it on every round, so the describe does not declare it and the runner does not append
    //     it a second time
    def "D4: the describe leaves --strict-mcp-config to the policy compilation"() {
        expect:
        !over([:]).policyDisablingFlags().contains('--strict-mcp-config')
    }

    def "FR7: with no base URL configured the egress host is the provider's own"() {
        expect:
        over([:]).egress() == ['api.anthropic.com']
    }

    def "FR7: the settings schema is the dialect's, and its wire form satisfies the contract's describe schema"() {
        given:
        def describe = over([:])

        when: 'the describe is written in the contract\'s wire form'
        def written = ExecutorContractJson.writer().writeValueAsString(describe)

        then: 'the schema is the dialect\'s, holding exactly its keys'
        describe.settingsSchema() == ClaudeSettings.schema()
        describe.settingsSchema().get('properties').fieldNames().toList() as Set ==
                [
                    'allowedTools',
                    'disallowedTools',
                    'maxTurns',
                    'roundTimeout'
                ] as Set
        !describe.settingsSchema().get('additionalProperties').asBoolean()

        and: 'the written describe is one the contract\'s describe schema accepts'
        WireSchemas.judge(WireDocument.DESCRIBE, written).isEmpty()
    }

    // FR14 of extract-agent-round-runner (task 4.0a): run assembly builds the dialect for every run, so
    //     building it reads no secret; the base URL is read, and a host-less one refused, at describe
    def "FR7, FR14: building the dialect reads no secret; each describe reads the base URL, refusing one with no host"() {
        given:
        def read = []
        def values = { String name ->
            read << name
            Optional.of('not a url')
        } as ChildEnvValues

        when:
        def dialect = ClaudeDialect.of('claude', UntrustedText.subprocess('2.1.0'), ChildEnvAllowlist.of([], [], values))

        then:
        read.isEmpty()

        when:
        dialect.describe()

        then:
        def refused = thrown(IllegalArgumentException)
        refused.message.startsWith('ANTHROPIC_BASE_URL names no host')
        read == ['ANTHROPIC_BASE_URL']
    }

    private static Describe over(Map<String, String> values) {
        ClaudeDialect.of('claude', UntrustedText.subprocess('2.1.0'),
                ChildEnvAllowlist.of([], [], TestChildEnvironment.valuesOf(values))).describe()
    }
}
