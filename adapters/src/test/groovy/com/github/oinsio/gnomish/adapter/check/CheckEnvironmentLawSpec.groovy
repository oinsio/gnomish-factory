package com.github.oinsio.gnomish.adapter.check

import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentUnavailableException
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.app.workspace.RecordedAttemptCommitWorkspace
import com.github.oinsio.gnomish.app.workspace.fake.ClosedRounds
import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.sandbox.EnvironmentLaw
import com.github.oinsio.gnomish.sandbox.LawDir
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import java.nio.file.Files
import java.nio.file.Path
import java.util.function.BiFunction
import java.util.function.Function
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR1 of harden-verification-integrity (design D8 as amended 2026-12-02 and 2026-12-04): every check
 * environment is sealed with the run's law right after its materialize — the host source's per check,
 * the sandbox source's verification box once per chain and each request's fresh box — and a law that
 * cannot be sealed leaves the check with no environment, nothing kept. The installation's runner,
 * bound to no run, serves no check.
 */
class CheckEnvironmentLawSpec extends Specification {

    private static final String SHA = 'a'.repeat(40)

    @TempDir
    Path tempDir

    def law = Mock(EnvironmentLaw)

    private SandboxCheckEnvironmentSource sandbox(TaskExecutionEnvironment box) {
        new SandboxCheckEnvironmentSource(
                ({ String commit ->
                    box
                } as Function<String, TaskExecutionEnvironment>),
                RequestBoxesFixture.both({ String commit, List<String> grant ->
                    box
                } as BiFunction<String, List<String>, TaskExecutionEnvironment>),
                'gnomish/t',
                law)
    }

    def "FR1: the verification box is sealed right after its materialize, once for the chain"() {
        given:
        def box = Mock(TaskExecutionEnvironment)
        def checks = sandbox(box)
        def workspace = new RecordedAttemptCommitWorkspace(ClosedRounds.at(SHA))

        when:
        checks.acquire(VerifyChecks.command('npm ci'), workspace).close()
        checks.acquire(VerifyChecks.command('npm test'), workspace).close()

        then:
        1 * box.materialize('gnomish/t', SHA)

        then:
        1 * law.seal(box)
        0 * law.seal(_)
    }

    def "FR1: a request's fresh box is sealed right after its materialize"() {
        given:
        def box = Mock(TaskExecutionEnvironment)

        when:
        sandbox(box).freshBox(SHA, [])

        then:
        1 * box.materialize('gnomish/t', SHA)

        then:
        1 * law.seal(box)
    }

    def "FR1: a box the law cannot be sealed into is disposed and the check has no environment"() {
        given:
        def box = Mock(TaskExecutionEnvironment)
        law.seal(box) >> {
            throw new UncheckedIOException(new IOException('law unreadable'))
        }

        when:
        sandbox(box).acquire(VerifyChecks.command('true'), new RecordedAttemptCommitWorkspace(ClosedRounds.at(SHA)))

        then:
        def e = thrown(CheckEnvironmentUnavailableException)
        e.message.contains('law unreadable')
        e.unavailability() == CheckEnvironmentUnavailableException.Unavailability.LAW_NOT_SEALED
        1 * box.dispose()
    }

    def "FR1: a host check environment is sealed with the run's law, and the child finds it"() {
        given:
        def source = new HostCheckEnvironmentSource(new VirtualClock(), TestChildEnvironment.hostAllowlist(), law)
        TaskExecutionEnvironment sealedInto = null

        when:
        def acquired = source.acquire(VerifyChecks.command('true'), new DirectoryWorkspace(tempDir))

        then:
        1 * law.seal(_) >> { TaskExecutionEnvironment env ->
            sealedInto = env
            new LawDir(env.scratchRoot())
        }
        acquired.environment().is(sealedInto)

        cleanup:
        acquired?.close()
    }

    def "FR1: a host check whose law cannot be sealed has no environment, and its scratch area is gone"() {
        given:
        Path scratch = null
        def failing = { TaskExecutionEnvironment env ->
            scratch = Path.of(env.scratchRoot())
            throw new UncheckedIOException(new IOException('law unreadable'))
        } as EnvironmentLaw
        def source = new HostCheckEnvironmentSource(new VirtualClock(), TestChildEnvironment.hostAllowlist(), failing)

        when:
        source.acquire(VerifyChecks.command('true'), new DirectoryWorkspace(tempDir))

        then:
        def e = thrown(CheckEnvironmentUnavailableException)
        e.message.contains('law unreadable')
        e.unavailability() == CheckEnvironmentUnavailableException.Unavailability.LAW_NOT_SEALED
        scratch != null
        !Files.exists(scratch)
    }

    def "FR1: the installation's runner, bound to no run, serves no check environment"() {
        given:
        def runless = new RunlessCheckEnvironments()

        when:
        runless.acquire(VerifyChecks.command('true'), new DirectoryWorkspace(tempDir))

        then:
        def e = thrown(CheckEnvironmentUnavailableException)
        e.message.contains("no run's law")
        e.unavailability() == CheckEnvironmentUnavailableException.Unavailability.UNSERVABLE

        when: 'the end of a chain it never served'
        runless.chainEnded(new AttemptKey('T-1', 'build', 0))

        then:
        noExceptionThrown()
    }
}
