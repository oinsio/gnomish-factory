package com.github.oinsio.gnomish.e2e

import com.github.oinsio.gnomish.adapter.agent.claude.ClaudeEnvironment
import com.github.oinsio.gnomish.e2e.paidsmoke.PaidSmokeCredentials
import spock.lang.Specification

/**
 * The credentials the paid smoke hands a factory round ({@link PaidSmokeCredentials}), checked in
 * every build: the paid specs run only by hand, so a precondition that stopped naming the variables,
 * or a credential the helper stopped passing, would otherwise surface only when money is spent.
 *
 * <p>Implements NFR-S2 of harden-verification-integrity.
 */
class PaidSmokeCredentialsSpec extends Specification {

    def "NFR-S2: the describe's credential variables are taken, blanks and other variables left out"() {
        given:
        def environment = [ANTHROPIC_BASE_URL: 'https://example.test', ANTHROPIC_API_KEY: 'key',
            CLAUDE_CODE_OAUTH_TOKEN: ' ', HOME: '/home/operator']

        expect:
        PaidSmokeCredentials.variables(environment) == [ANTHROPIC_BASE_URL: 'https://example.test', ANTHROPIC_API_KEY: 'key']
    }

    def "NFR-S2: a secret among them satisfies the precondition (#name)"() {
        expect:
        PaidSmokeCredentials.required([(name): 'secret']) == [(name): 'secret']

        where:
        name << ClaudeEnvironment.SECRETS
    }

    def "NFR-S2: without a secret the precondition fails naming the variables to export"() {
        when:
        PaidSmokeCredentials.required([ANTHROPIC_BASE_URL: 'https://example.test', ANTHROPIC_MODEL: 'sonnet'])

        then:
        def failure = thrown(IllegalStateException)
        ClaudeEnvironment.SECRETS.every { failure.message.contains(it) }
    }
}
