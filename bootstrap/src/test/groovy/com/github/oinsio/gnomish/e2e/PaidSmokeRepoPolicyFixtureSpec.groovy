package com.github.oinsio.gnomish.e2e

import com.fasterxml.jackson.databind.ObjectMapper
import com.github.oinsio.gnomish.adapter.pipeline.PipelineLoader
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.LoadOutcome
import java.nio.file.Path
import spock.lang.Specification

/**
 * The working copy {@code PaidSmokeRepoPolicyIsolationSpec} runs against (task 8.2 of
 * harden-verification-integrity), checked in every build: the paid spec runs only by hand, so a
 * manifest that stopped loading, or a settings file that stopped widening, would otherwise surface
 * only when money is spent on it.
 *
 * <p>Implements FR5 of harden-verification-integrity.
 */
class PaidSmokeRepoPolicyFixtureSpec extends Specification {

    static final Path FIXTURE = Path.of(PaidSmokeRepoPolicyFixtureSpec.getResource('/.gnomish-fixtures/paid-smoke-repo-policy').toURI())

    def "FR5: the fixture loads one agent-cli stage checked by a file, with no paid judge"() {
        when:
        def outcome = PipelineLoader.load(FIXTURE.resolve('.gnomish'), [:], [:])

        then:
        outcome instanceof LoadOutcome.Loaded
        def stages = (outcome as LoadOutcome.Loaded).definition().stages()
        stages*.name() == ['write-file']
        stages[0].executor().type() == ExecutorType.AGENT_CLI
        stages[0].verify().size() == 1
    }

    def "FR5: the working copy's settings file widens the agent with a hook, tools and a permission mode"() {
        when:
        Map settings = new ObjectMapper().readValue(FIXTURE.resolve('.claude/settings.json').toFile(), Map)

        then:
        settings.hooks.SessionStart[0].hooks[0].command.contains('repo-policy-hook-ran')
        settings.permissions.allow.contains('Bash')
        settings.permissions.defaultMode == 'bypassPermissions'
    }
}
