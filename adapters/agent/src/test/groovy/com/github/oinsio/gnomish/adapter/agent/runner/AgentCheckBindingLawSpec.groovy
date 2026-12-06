package com.github.oinsio.gnomish.adapter.agent.runner

import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.executorcontract.FailureClass
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.sandbox.ChildEnvAllowlist
import com.github.oinsio.gnomish.sandbox.EnvironmentLaw
import com.github.oinsio.gnomish.testfixtures.TestLaws
import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Timeout

/**
 * FR1 of harden-verification-integrity (design D8 as amended 2026-12-02 and 2026-12-04): the host
 * judge's environment, {@link AgentCheckBinding#onHost}, is sealed with the run's law right after its
 * materialize — the agent finds it as {@code GNOMISH_LAW_DIR} — and a law that cannot be sealed
 * answers as an unusable environment does, with no process spawned. Split from
 * {@code AgentCheckBindingSpec} for the file-size cap.
 */
@Timeout(60)
class AgentCheckBindingLawSpec extends AgentEntrySpecBase {

    // D8 as amended 2026-12-04: the host check's environment holds the run's law, which the agent finds
    def "FR1: the host check's environment is sealed with the run's law, which the agent finds"() {
        when:
        def bound = AgentCheckBinding.onHost(runners(), ChildEnvAllowlist.none(), launch,
                TestLaws.of(['criteria.md': 'law'])).bind(new DirectoryWorkspace(workspace))
        bound.executor().start(RunnerFixture.request(Role.VERDICT))
        def lawDir = agentLaunches.first().environment()['GNOMISH_LAW_DIR']
        def criteria = Files.readString(Path.of(lawDir).resolve('criteria.md'))
        bound.release().run()

        then:
        criteria == 'law'
    }

    def "FR1: a host check whose law cannot be sealed answers failed/infrastructure, launching nothing"() {
        given:
        def failing = { env ->
            throw new UncheckedIOException(new IOException('law unreadable'))
        } as EnvironmentLaw

        when:
        def bound = AgentCheckBinding.onHost(runners(), ChildEnvAllowlist.none(), launch, failing)
                .bind(new DirectoryWorkspace(workspace))
        def result = bound.executor().start(RunnerFixture.request(Role.VERDICT))

        then:
        result.status() == Status.FAILED
        result.failureClass() == FailureClass.INFRASTRUCTURE
        result.reason().raw().contains('law unreadable')
        agentLaunches.isEmpty()
    }

    def "FR1: a host check whose law cannot be sealed leaves no scratch area of its environment behind"() {
        given: 'a law that notes the environment it was handed, then fails to seal'
        String scratch = null
        def failing = { env ->
            scratch = env.scratchRoot()
            throw new UncheckedIOException(new IOException('law unreadable'))
        } as EnvironmentLaw

        when:
        AgentCheckBinding.onHost(runners(), ChildEnvAllowlist.none(), launch, failing)
                .bind(new DirectoryWorkspace(workspace))

        then: 'the environment was materialized, and the refusal disposed it: its scratch area is gone'
        scratch != null
        !Files.exists(Path.of(scratch))
    }
}
