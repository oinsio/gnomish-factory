package com.github.oinsio.gnomish.adapter.check

import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentUnavailableException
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
 * disposed before a failed materialization surfaces as unavailable. A {@code judge} request's box is
 * built as the judge's, a {@code program} request's as a verification box (FR11 of
 * harden-verification-integrity; design D14). The command check's boxes are
 * {@link SandboxCheckEnvironmentSourceSpec}'s.
 */
class SandboxProgramBoxSourceSpec extends Specification {

    private static final String SHA = 'a'.repeat(40)

    private static final Function<String, TaskExecutionEnvironment> NO_VERIFICATION_BOX = { String commit ->
        throw new IllegalStateException('no command-check box expected')
    } as Function<String, TaskExecutionEnvironment>

    private static final BiFunction<String, List<String>, TaskExecutionEnvironment> NO_JUDGE_BOX = { String commit, List<String> grant ->
        throw new IllegalStateException('a program request asked for a judge box')
    } as BiFunction<String, List<String>, TaskExecutionEnvironment>

    def "FR11, D6: a program check's box is built for the executor's grant, materialized at the named commit and disposed on close"() {
        given:
        def fresh = Mock(TaskExecutionEnvironment)
        def grants = []
        def served = []
        def source = new SandboxCheckEnvironmentSource(NO_VERIFICATION_BOX,
                new SandboxCheckEnvironmentSource.RequestBoxes(({ String commit, List<String> grant ->
                    served << commit
                    grants << grant
                    fresh
                } as BiFunction<String, List<String>, TaskExecutionEnvironment>), NO_JUDGE_BOX), 'gnomish/t', TestLaws.recording())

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

    // FR11 of harden-verification-integrity; design D14: a judge request's box is built as the
    //     judge's, with the judge's grant, at the named commit, and disposed on close
    def "FR11, D14: a judge request's box is built as the judge's, never as a program check's verification box"() {
        given:
        def fresh = Mock(TaskExecutionEnvironment)
        def asked = []
        def source = new SandboxCheckEnvironmentSource(NO_VERIFICATION_BOX,
                new SandboxCheckEnvironmentSource.RequestBoxes(({ String commit, List<String> grant ->
                    throw new IllegalStateException('a judge request asked for a program check\'s box')
                } as BiFunction<String, List<String>, TaskExecutionEnvironment>), ({ String commit, List<String> grant ->
                    asked << [commit, grant]
                    fresh
                } as BiFunction<String, List<String>, TaskExecutionEnvironment>)), 'gnomish/t', TestLaws.recording())

        when:
        def acquired = source.judgeBox(SHA, ['api.judge.example'])

        then:
        1 * fresh.materialize('gnomish/t', SHA)
        asked == [[SHA, ['api.judge.example']]]
        acquired.environment().is(fresh)

        when:
        acquired.close()

        then:
        1 * fresh.dispose()
    }

    def "NFR-R1: a program check's box that fails to materialize is disposed and surfaces as unavailable"() {
        given:
        def fresh = Mock(TaskExecutionEnvironment)
        def source = new SandboxCheckEnvironmentSource(NO_VERIFICATION_BOX,
                RequestBoxesFixture.both({ String commit, List<String> grant ->
                    fresh
                } as BiFunction<String, List<String>, TaskExecutionEnvironment>), 'gnomish/t', TestLaws.recording())

        when:
        source.freshBox(SHA, [])

        then:
        1 * fresh.materialize('gnomish/t', SHA) >> {
            throw new RuntimeException('docker died')
        }
        1 * fresh.dispose()
        def e = thrown(CheckEnvironmentUnavailableException)
        e.unavailability() == CheckEnvironmentUnavailableException.Unavailability.BOX_NOT_CREATED
    }
}
