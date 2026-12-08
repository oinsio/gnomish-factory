package com.github.oinsio.gnomish.adapter.agent.runner

import com.github.oinsio.gnomish.executorcontract.FailureClass
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.executorcontract.UsageProvenance
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * A reply that declines to choose, through the runner (FR4, FR6, UX2 of add-decision-arbiter; design
 * D18 as amended): on a {@code decision} request it is the contract's {@code failed/quality} whose
 * reason is the analysis — the form a consult reads as cannot-decide — and writes no answer file; on
 * any other role it is a reply the role does not have, no result. The fake dialect's {@code answer
 * declined <analysis>} event scripts it.
 */
class AgentRoundDeclinedSpec extends Specification {

    @TempDir
    Path workspace

    @TempDir
    Path stderrParent

    RunnerFixture fixture

    def setup() {
        fixture = new RunnerFixture(workspace: workspace, stderrParent: stderrParent)
        fixture.dialect.forms[Role.TRANSFORM] = FakeDialect.SCHEMA
    }

    def "D18: a decision round that declines is failed/quality with its analysis as the reason, and writes no answer file"() {
        given:
        Path written = null

        when:
        def result = fixture.start(RunnerFixture.request(Role.DECISION),
                RunnerFixture.exited(0, 'hello m s\nanswer declined no rule covers the fork\ndone ok\n'),
                { Path answer, Path err -> written = answer })

        then:
        result.status() == Status.FAILED
        result.failureClass() == FailureClass.QUALITY
        result.infrastructureReason() == null
        result.reason().raw() == 'no rule covers the fork'
        result.answer() == null
        result.usage().provenance() == UsageProvenance.REPORTED
        !Files.exists(written)
    }

    def "D18: a #role round whose reply declines is no result, never a quality failure"() {
        when:
        def result = fixture.start(RunnerFixture.request(role),
                RunnerFixture.exited(0, 'hello m s\nanswer declined no rule covers the fork\ndone ok\n'))

        then:
        result.status() == Status.FAILED
        result.failureClass() == FailureClass.INFRASTRUCTURE
        result.infrastructureReason() == InfrastructureReason.NO_RESULT
        result.reason().raw().startsWith("agent executor 'fake': declined to choose, which a ${role.wire()} request does not answer")
        !result.reason().raw().contains('no rule covers the fork')
        result.answer() == null
        result.usage().provenance() == UsageProvenance.REPORTED

        where:
        role << [Role.TRANSFORM, Role.VERDICT]
    }
}
