package com.github.oinsio.gnomish.adapter.agent.runner

import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentUnavailableException
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentUnavailableException.Unavailability
import com.github.oinsio.gnomish.app.port.check.FreshBoxSource
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.domain.engine.port.AttemptCommitWorkspace
import com.github.oinsio.gnomish.executorcontract.FailureClass
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.executorcontract.Usage
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.sandbox.EnvironmentLaw
import com.github.oinsio.gnomish.testfixtures.TestLaws
import spock.lang.Timeout

/**
 * FR11 of add-decision-arbiter (design D13): the check half of an agent entry, {@link
 * AgentCheckBinding}, names the reason of a request it cannot place. Only a box the container
 * runtime could not create is an {@code environment} failure; a failed self-check, a law that
 * could not be sealed — in a box or on the host — a failure the source did not type, and a working
 * copy the placement cannot use are {@code refused}. Split from {@code AgentCheckBindingSpec} for
 * the file-size cap.
 */
@Timeout(60)
class AgentCheckBindingReasonSpec extends AgentEntrySpecBase {

    def "a box the source cannot give for #why answers failed/infrastructure with the reason #reason"() {
        given:
        FreshBoxSource boxes = { String commit, List<String> egress ->
            throw failure
        } as FreshBoxSource

        when:
        def result = AgentCheckBinding.inFreshBoxes(runners(), boxes).bind({
            -> 'abc123'
        } as AttemptCommitWorkspace)
        .executor().start(RunnerFixture.request(Role.VERDICT))

        then:
        result.failureClass() == FailureClass.INFRASTRUCTURE
        result.infrastructureReason() == reason
        // FR12, D14 as amended 2026-12-07: no request reached the executor, so nothing was spent
        result.usage() == Usage.knownZero()
        agentLaunches.isEmpty()

        where:
        why | failure || reason
        'a box the runtime could not create' | unavailable(Unavailability.BOX_NOT_CREATED) || InfrastructureReason.ENVIRONMENT
        'a failed self-check' | unavailable(Unavailability.SELF_CHECK_FAILED) || InfrastructureReason.REFUSED
        'a law that could not be sealed' | unavailable(Unavailability.LAW_NOT_SEALED) || InfrastructureReason.REFUSED
        'a failure the source did not type' | new IllegalStateException('no image') || InfrastructureReason.REFUSED
    }

    def "a working copy that names no attempt commit is refused"() {
        when:
        def result = AgentCheckBinding.inFreshBoxes(runners(), Stub(FreshBoxSource))
                .bind(new DirectoryWorkspace(workspace)).executor().start(RunnerFixture.request(Role.VERDICT))

        then:
        result.infrastructureReason() == InfrastructureReason.REFUSED
        // D14 as amended 2026-12-07: a refusal before the box keeps ABSENT; it is never issued again
        result.usage() == Usage.absent()
    }

    def "on the host, a working copy with no directory and a law that cannot be sealed are refused"() {
        given:
        def failing = { env ->
            throw new UncheckedIOException(new IOException('law unreadable'))
        } as EnvironmentLaw

        expect:
        AgentCheckBinding.onHost(runners(), ChildEnvAllowlist.none(), launch, TestLaws.empty())
                .bind({ -> 'abc123' } as AttemptCommitWorkspace).executor()
                .start(RunnerFixture.request(Role.VERDICT)).infrastructureReason() == InfrastructureReason.REFUSED
        AgentCheckBinding.onHost(runners(), ChildEnvAllowlist.none(), launch, failing)
                .bind(new DirectoryWorkspace(workspace)).executor()
                .start(RunnerFixture.request(Role.VERDICT)).infrastructureReason() == InfrastructureReason.REFUSED
    }

    private static CheckEnvironmentUnavailableException unavailable(Unavailability unavailability) {
        new CheckEnvironmentUnavailableException(unavailability, 'check box could not be materialized')
    }
}
