package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import spock.lang.Specification

/**
 * NFR-O1, FR16 of fix-operator-blockers: Spring Boot's own failure record is suppressed exactly
 * for the failures {@link RunExceptionReporting} already reported, and kept for everything else.
 */
class ReportedFailureExceptionReporterSpec extends Specification {

    def reporter = new ReportedFailureExceptionReporter()

    // Scenario: cli/cli-arguments / A usage error is one line
    // Scenario: cli/cli-arguments / A completed take is not an unhandled failure
    def "FR16: claims a failure the runner already reported (#failure.class.simpleName)"() {
        expect:
        reporter.reportException(failure)

        where:
        failure << [
            new UsageException('unknown option --x'),
            new TaskNotFoundException('PROJ-1'),
            new TakeExitCodeException(0),
            new ServeExitCodeException(1),
            // FR9 of supervise-daemon-loops-and-embed-dashboard: the loop's give-up ERROR is the report
            new DashboardDisabledException(),
            // FR6 of add-doctor-command: the doctor report is already on stdout
            new DoctorFailedException(1),
            // FR7 of add-project-registry: the loader printed the report before the context existed
            new ConfigurationViolationsException([
                'factory.x is not a known key'
            ]),
            // FR14 of add-subscription-limit-gate: the run printed the hold's line on stderr
            new ProviderHoldRefusal('claude', InfrastructureReason.QUOTA, null, ModelScope.ALL)
        ]
    }

    // Scenario: cli/cli-arguments / An unclassified fault keeps its trace
    // Scenario: cli/cli-arguments / A failure before any command keeps the framework's report
    def "FR16: leaves an unclassified fault to Spring Boot's own record"() {
        expect:
        !reporter.reportException(new IllegalStateException('boom'))
    }
}
