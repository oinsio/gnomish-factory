package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.branch.BranchQuarantineException
import com.github.oinsio.gnomish.app.port.git.BoxGitVersionRefusedException
import com.github.oinsio.gnomish.app.port.git.CloneRefFormatRefusedException
import com.github.oinsio.gnomish.app.port.git.GitVersionRefusedException
import com.github.oinsio.gnomish.app.port.git.UnsupportedStateFileVersionException
import com.github.oinsio.gnomish.app.port.run.ContainerRuntimeUnavailableException
import com.github.oinsio.gnomish.app.port.run.ImageContractRefusedException
import com.github.oinsio.gnomish.app.port.run.ProviderHoldLine
import com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.ConsultOptions
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.UsageCost
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneId
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import spock.lang.Specification

/**
 * UX3 of add-manual-run: how a failed run REPORTS itself. Every known failure family gets a calm,
 * single line on stderr instead of a stack trace, and every one of them is rethrown unchanged so
 * {@code RunExitCodeMapper} still maps the exit code — the reporting must never change what the
 * process exits with. Two families are deliberately quiet: a task-not-found already printed its own
 * message, and an interruption is a lifecycle signal rather than a reportable failure.
 *
 * <p>Added by task 8.7 of split-into-modules (design D13(c)).
 */
class RunExceptionReportingSpec extends Specification implements StdoutCaptureFixture {

    private static final Logger LOG = LoggerFactory.getLogger(RunExceptionReportingSpec)

    /** The operator's zone the reporter is handed: never the machine's, so the line is the same everywhere. */
    private static final ZoneId MOSCOW = ZoneId.of('Europe/Moscow')

    /** The operator's accounts: {@code claude} runs under {@code team-a}, graded as the run's load grades it. */
    private static final ProviderAccounts ACCOUNTS = ProviderAccounts.gradedAtLoad([claude: 'team-a'])

    /** What the reporter rethrew, captured so a scenario can assert it travelled through UNCHANGED. */
    private Throwable rethrown = null

    /**
     * Runs {@code action} through the reporter and returns what it wrote to stderr. The rethrow is
     * captured rather than propagated, since both halves — the line and the exception — belong to
     * the same scenario and a propagating call would lose the captured output.
     */
    private String reportOf(RunExceptionReporting.ThrowingAction action) {
        def originalErr = System.err
        def captured = new ByteArrayOutputStream()
        System.err = new PrintStream(captured, true, 'UTF-8')
        rethrown = null
        try {
            new RunExceptionReporting(liveErrorConsole(), new ProviderHoldLine(MOSCOW), ACCOUNTS).run(action, LOG)
        } catch (Throwable t) {
            rethrown = t
        } finally {
            System.err = originalErr
        }
        captured.toString('UTF-8')
    }

    // UX3: a clean run reports nothing at all — the reporter is a failure path, not a wrapper that
    // announces itself. And the action really runs: a reporter that skipped it would silently turn
    // every invocation into a no-op.
    def "runs the action and reports nothing when it succeeds"() {
        given:
        def ran = false

        when:
        def output = reportOf({
            ran = true
        } as RunExceptionReporting.ThrowingAction)

        then:
        ran
        output.isEmpty()
    }

    // UX3: the operator-error families print their OWN message — they were raised with text written
    // for a human, so wrapping or replacing it would lose the diagnosis.
    def "prints the exception's own message for the operator-error families"() {
        when:
        def output = reportOf({
            throw failure
        } as RunExceptionReporting.ThrowingAction)

        then: 'the message is printed, and the exception itself travels on unchanged'
        output.trim() == failure.message
        rethrown.is(failure)

        where:
        failure << [
            new UsageException('bad flag'),
            new PipelineLoadFailedException([
                'broken .gnomish/pipeline.yaml'
            ]),
            new InternalErrorException('corrupt branch'),
            new UnsupportedStateFileVersionException('task.json', 2, 1),
            // UX2 of own-git-transfer-argv: the floor refusal reads like a precondition
            new GitVersionRefusedException('2.51.0', '2.50.1', 'the seed clone relies on it'),
            // D13 of tighten-spec-contract: a factory clone off the reftable backend is a precondition
            new CloneRefFormatRefusedException('/clones/x', 'reftable', UntrustedText.subprocess('files')),
            new BoxGitVersionRefusedException('img:1', '2.56.0', UntrustedText.container('git version 2.43.0'), 'why'),
            // FR5 of add-sandbox-base-image: an image refused on its contract label is a precondition
            new ImageContractRefusedException('img:1', null, 'io.gnomish.image-contract', 2, 'rebuild'),
            // D19 of add-sandbox-base-image: the plan's unreachable runtime is the operator's precondition
            new ContainerRuntimeUnavailableException('the Docker runtime is unreachable — start Docker'),
            // FR7 of add-project-registry: the configuration report is its message
            new ConfigurationViolationsException([
                'factory.x is not a known key'
            ]),
            // FR18 of define-executor-contract: the two figures are the operator's line
            new UsageTotalsMismatchException('PROJ-1', UsageSnapshot.EMPTY,
            new UsageSnapshot([:], UsageCost.NONE, 1, null)),
            // FR23 of harden-verification-integrity: a foreign range ends run --resume with its diagnosis
            new BranchQuarantineException('PROJ-1', new BranchShape.ForeignRange('a' * 40, 'b' * 40))
        ]
    }

    // FR14, D19 of add-sandbox-base-image: the checks throw without logging, so the command a
    // precondition ends writes its one coded ERROR — the refusal and its fix, no stack — beside the
    // line it prints; every other operator-error family stays unlogged here.
    // Scenario: cli/manual-run / A precondition refusal in run exits 8, never 1
    // Scenario: sandbox/execution-environment / An image whose git is below the floor is refused before the seed clone
    def "an operator precondition writes one coded line with its message and no stack"() {
        given:
        def logs = LogCaptureSupport.attach(RunExceptionReportingSpec)

        when:
        def output = reportOf({
            throw failure
        } as RunExceptionReporting.ThrowingAction)

        then:
        output.trim() == failure.message
        rethrown.is(failure)

        and:
        logs.list.size() == 1
        logs.list[0].level == Level.ERROR
        logs.list[0].formattedMessage == OperatorEvent.COMMAND_OPERATOR_PRECONDITION_REFUSED.head() + failure.message
        logs.list[0].throwableProxy == null

        cleanup:
        logs.detach()

        where:
        failure << OperatorPreconditionRefusalSamples.kinds().collect {
            OperatorPreconditionRefusalSamples.of(it)
        }
    }

    def "an operator-error family that is no precondition writes no line"() {
        given:
        def logs = LogCaptureSupport.attach(RunExceptionReportingSpec)

        when:
        reportOf({
            throw new UsageException('bad flag')
        } as RunExceptionReporting.ThrowingAction)

        then:
        logs.list.isEmpty()

        cleanup:
        logs.detach()
    }

    // FR14, UX4 of add-subscription-limit-gate: a provider hold ends run with its one line on stderr —
    // the account (the operator's setting), the executor, the reason and the reset time in the operator's zone and in UTC — backed by one
    // coded WARN and no stack, and the refusal travels on to the exit-code mapper's 17. run has no
    // tracker, so nothing here or after it records a condition.
    // Scenario: cli/manual-run / A provider hold in run exits 17
    def "FR14, UX4: a provider hold prints the account, the executor, the reason and the reset time, warns once and exits 17"() {
        given:
        def logs = LogCaptureSupport.attach(RunExceptionReportingSpec)
        def held = new ProviderHoldRefusal('claude', InfrastructureReason.QUOTA,
                Instant.parse('2027-01-15T08:00:00Z'), ModelScope.ALL)
        def line = "gnomish run stopped: account 'team-a': executor 'claude' reported a provider hold (quota) until" +
                " 2027-01-15 11:00:00 Europe/Moscow (2027-01-15 08:00:00 UTC) on every model;" +
                ' the round is not recorded, no stage attempt is burned, and no condition is recorded'

        when:
        def output = reportOf({
            throw held
        } as RunExceptionReporting.ThrowingAction)

        then:
        output.trim() == line
        rethrown.is(held)
        new RunExitCodeMapper().getExitCode(rethrown) == 17

        and:
        logs.list.size() == 1
        logs.list[0].level == Level.WARN
        logs.list[0].formattedMessage == OperatorEvent.RUN_PROVIDER_HELD.head() + line
        logs.list[0].throwableProxy == null

        cleanup:
        logs.detach()
    }

    // FR16 of fix-operator-blockers; UX3, design D15: a task-not-found already printed a calm
    // message on stdout, so printing a second line here would say the same thing twice. The
    // take/serve exit carriers are the same shape: the command reported its own outcome and throws
    // only to hand Spring Boot the code (D16 of add-tracker-port) — a completed take is not an
    // unhandled failure.
    // Scenario: cli/cli-arguments / A completed take is not an unhandled failure
    def "stays silent for a failure the callee already reported"() {
        given:
        def logs = LogCaptureSupport.attach(RunExceptionReportingSpec)

        when:
        def output = reportOf({
            throw failure
        } as RunExceptionReporting.ThrowingAction)

        then:
        output.isEmpty()
        rethrown.is(failure)
        logs.list.isEmpty()

        cleanup:
        logs.detach()

        where:
        failure << [
            new TaskNotFoundException('PROJ-1'),
            new TakeExitCodeException(0),
            new ServeExitCodeException(1),
            // FR9 of supervise-daemon-loops-and-embed-dashboard: the loop logged its give-up ERROR
            new DashboardDisabledException(),
            // FR6 of add-doctor-command: the doctor report is already on stdout
            new DoctorFailedException(1),
            // FR12, UX2 of define-executor-contract: the kit's report is already on stdout
            new ExecutorVerifyFailedException(3),
            // FR22 of harden-verification-integrity: the admission's one line is already on stdout
            AdmissionStoppedException.refused('PROJ-1'),
            AdmissionStoppedException.undelivered('PROJ-1')
        ]
    }

    // FR1, FR2, NFR-O1 of make-run-headless: a stop's render is already on stdout, so nothing more
    // reaches stderr — but the resume command reaches the log at INFO, with the task id.
    def "a run stop prints nothing more and logs its return path at INFO"() {
        given:
        def logs = LogCaptureSupport.attach(RunExceptionReportingSpec)
        def returnPath = new TerminalOutcomeRender.ReturnPath(Path.of('/work/clone'), 'manual-7')
        def stop = new RunParkedException(
                new TaskOutcome.Escalated(StartStates.at('build'), FinalContextFixture.ANY, new EscalationReport.AttemptsExhausted(3)), returnPath)

        when:
        def output = reportOf({
            throw stop
        } as RunExceptionReporting.ThrowingAction)

        then:
        output.isEmpty()
        rethrown.is(stop)

        and:
        logs.list.size() == 1
        logs.list[0].level == Level.INFO
        logs.list[0].formattedMessage ==
                'task manual-7 stopped escalated; To continue: gnomish run --dir=/work/clone --resume=manual-7 [--decision="..."]'

        cleanup:
        logs.detach()
    }

    // FR4, NFR-O1 of make-run-headless: a resume refused for want of a decision has already restated
    // the question on stdout, so stderr stays empty — and the resume command, decision included,
    // reaches the log at INFO with the task id.
    def "a refused decision-less resume prints nothing more and logs its return path at INFO"() {
        given:
        def logs = LogCaptureSupport.attach(RunExceptionReportingSpec)
        def returnPath = new TerminalOutcomeRender.ReturnPath(Path.of('/work/clone'), 'manual-7')
        def refused = new DecisionRequiredException(
                new TaskOutcome.Escalated(StartStates.at('build'), FinalContextFixture.ANY,
                new EscalationReport.DecisionNeeded(UntrustedText.agent('which database?'), ConsultOptions.ofGnome([]))), returnPath)

        when:
        def output = reportOf({
            throw refused
        } as RunExceptionReporting.ThrowingAction)

        then:
        output.isEmpty()
        rethrown.is(refused)

        and:
        logs.list.size() == 1
        logs.list[0].level == Level.INFO
        logs.list[0].formattedMessage ==
                'task manual-7 still needs a decision; To continue: gnomish run --dir=/work/clone --resume=manual-7 [--decision="..."]'

        cleanup:
        logs.detach()
    }

    // UX3: anything unclassified is the generic fallback — named as a run failure and carrying the
    // cause's message, so an unexpected fault is still legible without a stack trace.
    // Scenario: cli/cli-arguments / An unclassified fault keeps its trace
    def "reports an unclassified failure as a run failure, carrying its message"() {
        given: 'the reporter logs through the caller-supplied logger, which here is this spec class'
        def logs = LogCaptureSupport.attach(RunExceptionReportingSpec)

        when:
        def output = reportOf({
            throw new IllegalStateException('boom')
        } as RunExceptionReporting.ThrowingAction)

        then:
        output.contains('gnomish run failed: boom')
        rethrown instanceof IllegalStateException

        and: 'FR15 of harden-logging-observability: the calm stderr line is backed by a coded WARN carrying the stack'
        def event = logs.list.find {
            it.formattedMessage.startsWith(OperatorEvent.RUN_UNHANDLED_EXCEPTION.head())
        }
        event != null
        event.level == Level.WARN
        event.throwableProxy != null

        cleanup:
        logs.detach()
    }

    // UX3: an I/O fault takes the same fallback — it is a checked exception the action may throw,
    // and it must not escape unreported.
    def "reports an I/O fault through the same fallback"() {
        when:
        def output = reportOf({
            throw new IOException('disk on fire')
        } as RunExceptionReporting.ThrowingAction)

        then:
        output.contains('gnomish run failed: disk on fire')
        rethrown instanceof IOException
    }

    // Interruption is a lifecycle signal, not a failure — a `serve` feed loop interrupted mid-run
    // is a requested stop, so it is neither classified nor reported, only propagated.
    def "propagates an interruption without reporting it"() {
        when:
        def output = reportOf({
            throw new InterruptedException('stop')
        } as RunExceptionReporting.ThrowingAction)

        then:
        output.isEmpty()
        rethrown instanceof InterruptedException
    }
}
