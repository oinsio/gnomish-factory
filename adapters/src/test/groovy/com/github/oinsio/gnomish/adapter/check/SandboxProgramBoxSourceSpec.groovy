package com.github.oinsio.gnomish.adapter.check

import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.testfixtures.TestLaws
import java.util.function.BiFunction
import java.util.function.Function
import spock.lang.Specification

/**
 * FR3, FR11, NFR-S1 of migrate-verify-to-executor-contract (design D6, D11 as amended 2026-11-14):
 * the sandboxed check source as a {@code program} verdict check's {@link
 * com.github.oinsio.gnomish.app.port.check.FreshBoxSource} — each request's box built for the
 * executor's own grant and created for the commit its binding names (its served label, design D14
 * as amended of harden-verification-integrity), materialized there, disposed on release, and
 * disposed before a failed materialization surfaces as unavailable. The command check's boxes are
 * {@link SandboxCheckEnvironmentSourceSpec}'s.
 */
class SandboxProgramBoxSourceSpec extends Specification {

    private static final String SHA = 'a'.repeat(40)

    private static final Function<String, TaskExecutionEnvironment> NO_VERIFICATION_BOX = { String commit ->
        throw new IllegalStateException('no command-check box expected')
    } as Function<String, TaskExecutionEnvironment>

    def "FR11, D6: a program check's box is built for the executor's grant, materialized at the named commit and disposed on close"() {
        given:
        def fresh = Mock(TaskExecutionEnvironment)
        def grants = []
        def served = []
        def source = new SandboxCheckEnvironmentSource(NO_VERIFICATION_BOX,
                ({ String commit, List<String> grant ->
                    served << commit
                    grants << grant
                    fresh
                } as BiFunction<String, List<String>, TaskExecutionEnvironment>), 'gnomish/t', TestLaws.recording())

        when:
        def acquired = source.freshBox(SHA, ['api.acme.example'])

        then:
        1 * fresh.materialize('gnomish/t', SHA)
        grants == [['api.acme.example']]
        served == [SHA]
        acquired.environment().is(fresh)
        0 * fresh.dispose()

        when:
        acquired.close()

        then:
        1 * fresh.dispose()
    }

    def "NFR-R1: a program check's box that fails to materialize is disposed and surfaces as unavailable"() {
        given:
        def fresh = Mock(TaskExecutionEnvironment)
        def source = new SandboxCheckEnvironmentSource(NO_VERIFICATION_BOX,
                ({ String commit, List<String> grant ->
                    fresh
                } as BiFunction<String, List<String>, TaskExecutionEnvironment>), 'gnomish/t', TestLaws.recording())

        when:
        source.freshBox(SHA, [])

        then:
        1 * fresh.materialize('gnomish/t', SHA) >> {
            throw new RuntimeException('docker died')
        }
        1 * fresh.dispose()
        thrown(CheckEnvironmentUnavailableException)
    }
}
