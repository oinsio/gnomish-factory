package com.github.oinsio.gnomish.adapter.check

import static com.github.oinsio.gnomish.adapter.check.ShellExecutorDescribeSpec.verdict

import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentSource
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentUnavailableException
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentUnavailableException.Unavailability
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.app.workspace.RecordedAttemptCommitWorkspace
import com.github.oinsio.gnomish.app.workspace.fake.ClosedRounds
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.executorcontract.FailureClass
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.executorcontract.Usage
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.sandbox.EnvironmentLaw
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import com.github.oinsio.gnomish.sandbox.environment.SelfCheckFailedException
import com.github.oinsio.gnomish.testfixtures.TestLaws
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import java.util.function.Function
import spock.lang.Specification
import spock.lang.TempDir

/**
 * FR11 of add-decision-arbiter (design D13): from the box of a check to the contract's result, the
 * reason of a box that could not serve the check — {@link SandboxCheckEnvironmentSource} types the
 * failure, {@link ShellCommandCheckRunner} and {@link ShellExecutor} carry its reason. A failed
 * self-check (the box kept for inspection) and a law that could not be sealed are {@code refused},
 * since a repeat meets them again; only a box the runtime could not create is {@code environment}.
 */
class ShellExecutorBoxReasonSpec extends Specification {

    private static final String SHA = 'a'.repeat(40)

    @TempDir
    Path tempDir

    // Scenario: executor/wire-contract / A failed self-check is reported as refused
    def "a check whose box #why answers failed/infrastructure with the reason #reason"() {
        given:
        def box = Mock(TaskExecutionEnvironment)
        box.materialize('gnomish/t', SHA) >> { args ->
            if (failure != null) {
                throw failure
            }
        }
        def source = new SandboxCheckEnvironmentSource(({ String commit ->
            box
        } as Function<String, TaskExecutionEnvironment>),
        RequestBoxesFixture.none(), 'gnomish/t', law)
        def runner = new ShellCommandCheckRunner(new VirtualClock()).withEnvironments(source)
        def logs = LogCaptureSupport.attach(ShellCommandCheckRunner)

        when:
        def result = new ShellExecutor(runner, VerifyChecks.command('pwd'),
                new RecordedAttemptCommitWorkspace(ClosedRounds.at(SHA))).start(verdict())

        then:
        result.status() == Status.FAILED
        result.failureClass() == FailureClass.INFRASTRUCTURE
        result.infrastructureReason() == reason
        // FR12, D14 as amended 2026-12-07: no command ran, so the failure costs the reported zero
        result.usage() == Usage.knownZero()
        // FR12, D14: only an unavailability no retry re-issues is warned about; a box the runtime
        //     could not create is re-issued by InfrastructureRetry, so its try leaves no WARN
        logs.list.any {
            it.formattedMessage.startsWith(OperatorEvent.COMMAND_CHECK_NO_ENVIRONMENT.head())
        } == (reason != InfrastructureReason.ENVIRONMENT)

        cleanup:
        logs.detach()

        where:
        why | failure | law || reason
        'failed its self-check' | new SelfCheckFailedException('non-root', 'uid 0') | TestLaws.recording() || InfrastructureReason.REFUSED
        'could not take the law' | null | sealFails() || InfrastructureReason.REFUSED
        'the runtime could not create' | new IllegalStateException('docker died') | TestLaws.recording() || InfrastructureReason.ENVIRONMENT
    }

    // FR5 of migrate-verify-to-executor-contract: the source's message is the result's reason
    def "an environment the source cannot serve for #unavailability is failed/infrastructure, #reason"() {
        given:
        def unavailable = { c, w ->
            throw new CheckEnvironmentUnavailableException(unavailability, 'fresh box could not be materialized')
        } as CheckEnvironmentSource
        def runner = new ShellCommandCheckRunner(new VirtualClock()).withEnvironments(unavailable)
        def logs = LogCaptureSupport.attach(ShellCommandCheckRunner)

        when:
        def result = new ShellExecutor(runner, VerifyChecks.command('pwd'), new DirectoryWorkspace(tempDir))
                .start(verdict())

        then:
        result.failureClass() == FailureClass.INFRASTRUCTURE
        result.infrastructureReason() == reason
        // FR12, D14 as amended 2026-12-07: no command ran, so the failure costs the reported zero
        result.usage() == Usage.knownZero()
        result.reason().raw() == 'fresh box could not be materialized'
        // FR12, D14: only an unavailability no retry re-issues is warned about; a box the runtime
        //     could not create is re-issued by InfrastructureRetry, so its try leaves no WARN
        logs.list.any {
            it.formattedMessage.startsWith(OperatorEvent.COMMAND_CHECK_NO_ENVIRONMENT.head())
        } == (reason != InfrastructureReason.ENVIRONMENT)

        cleanup:
        logs.detach()

        where:
        unavailability | reason
        Unavailability.BOX_NOT_CREATED | InfrastructureReason.ENVIRONMENT
        Unavailability.SELF_CHECK_FAILED | InfrastructureReason.REFUSED
        Unavailability.LAW_NOT_SEALED | InfrastructureReason.REFUSED
        Unavailability.UNSERVABLE | InfrastructureReason.REFUSED
    }

    private static EnvironmentLaw sealFails() {
        { env ->
            throw new UncheckedIOException(new IOException('law unreadable'))
        } as EnvironmentLaw
    }
}
