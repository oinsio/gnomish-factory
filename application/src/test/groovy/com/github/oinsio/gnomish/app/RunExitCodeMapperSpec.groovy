package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.branch.BranchQuarantineException
import com.github.oinsio.gnomish.app.port.git.CloneRefFormatRefusedException
import com.github.oinsio.gnomish.app.port.git.DivergedBranchException
import com.github.oinsio.gnomish.app.port.run.ContainerRuntimeUnavailableException
import com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.MismatchCause
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.RuleRef
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import spock.lang.Specification

/**
 * FR9, FR12, D10 of add-git-workflow, add-manual-run: every terminal exception type maps to
 * its documented exit code, including a fallback of 1 for anything unrecognized. FR7 of
 * make-run-headless: 10 and 11 come from the stop the run ended on, not from an EOF; FR4: a resume
 * refused for want of a decision is the same exit 10. D21 of model-task-run-aggregate: the one
 * mapper also answers for {@code take}, {@code serve} and {@code boxes rm}, whose exceptions carry
 * or name their code.
 */
class RunExitCodeMapperSpec extends Specification {

    private static final TaskState STATE = StartStates.at('build')
    private static final TerminalOutcomeRender.ReturnPath RETURN_PATH =
    new TerminalOutcomeRender.ReturnPath(Path.of('/work/clone'), 'manual-1')

    /**
     * FR18, D15 of add-subscription-limit-gate: the whole range of {@link RunExitCodeMapper},
     * spelled once — the codes the scenario "Retired code is never returned" lists.
     */
    private static final List<Integer> RUN_EXIT_CODES = List.of(0, 1, 2, 3, 5, 6, 7, 8, 9, 10, 11, 12, 15, 16, 17)

    /**
     * The mapping table, one row per terminal exception and its exit code, shared by the mapping
     * feature and the membership feature so a new row is checked by both.
     */
    private static final List<MappingRow> MAPPING = [
        row(new UsageException('bad flag'), 2),
        row(new PipelineLoadFailedException(['error line']), 3),
        row(new DivergedBranchException('PROJ-1', 'gnomish/PROJ-1', 'aaa', 'bbb'), 5),
        row(new TaskNotFoundException('PROJ-1'), 6),
        row(new BranchShapeRefusedException('PROJ-1', new BranchShape.Corrupt('state.json: truncated')), 7),
        // FR23 of harden-verification-integrity: a foreign range met by run --resume after its reconcile
        row(new BranchQuarantineException('PROJ-1', new BranchShape.ForeignRange('a' * 40, 'b' * 40)), 9),
        row(new RunParkedException(new TaskOutcome.Escalated(STATE, FinalContextFixture.ANY, new EscalationReport.AttemptsExhausted(3)), null), 10),
        row(new DecisionRequiredException(new TaskOutcome.Escalated(STATE, FinalContextFixture.ANY, new EscalationReport.AttemptsExhausted(3)), RETURN_PATH), 10),
        row(new RunParkedException(new TaskOutcome.Paused(STATE, FinalContextFixture.ANY, 'build'), null), 11),
        row(new AbortedException('persist failed'), 12),
        // FR22 of harden-verification-integrity: a refused admission and an undelivered one
        row(AdmissionStoppedException.refused('PROJ-1'), 15),
        row(AdmissionStoppedException.undelivered('PROJ-1'), 16),
        row(new InternalErrorException('task.json is absent'), 1),
        // FR9 of supervise-daemon-loops-and-embed-dashboard: a disabled standalone watch exits 1
        row(new DashboardDisabledException(), 1),
        // FR6 of add-doctor-command: a doctor run with a fail result exits 1
        row(new DoctorFailedException(2), 1),
        // FR12, UX2 of define-executor-contract: a conformance run with a failed case exits 1
        row(new ExecutorVerifyFailedException(1), 1),
        // FR14 of add-subscription-limit-gate: a provider hold, the code a held take shares
        row(new ProviderHoldRefusal('claude', InfrastructureReason.QUOTA, null, ModelScope.ALL), 17),
    ]

    /** One row of the mapping table: a terminal exception and the exit code it maps to. */
    private static final class MappingRow {
        final Throwable exception
        final int code

        MappingRow(Throwable exception, int code) {
            this.exception = exception
            this.code = code
        }
    }

    private static MappingRow row(Throwable exception, int code) {
        new MappingRow(exception, code)
    }

    private RunExitCodeMapper mapper = new RunExitCodeMapper()

    // Scenario: cli/manual-run / Retired code is never returned
    // Scenario: cli/manual-run / Each terminal outcome has its exit code
    // Scenario: cli/manual-run / Each tool failure has its exit code below 10
    // Scenario: cli/manual-run / A stopped admission exits with the codes of take
    def "getExitCode maps #exception.class.simpleName to #expectedCode"() {
        expect:
        mapper.getExitCode(exception) == expectedCode

        where:
        row << MAPPING
        exception = row.exception
        expectedCode = row.code
    }

    // FR15, D25 of add-signal-transitions
    // Scenario: cli/manual-run / A pipeline mismatch is an escalation, never an internal error
    def "a run that ended on a pipeline mismatch (#cause.class.simpleName) exits 10, whether or not it has a branch"() {
        given:
        def outcome = new TaskOutcome.Escalated(STATE, FinalContextFixture.ANY, new EscalationReport.PipelineMismatch(cause))

        expect:
        mapper.getExitCode(new RunParkedException(outcome, RETURN_PATH)) == 10
        mapper.getExitCode(new RunParkedException(outcome, null)) == 10

        where:
        cause << [
            new MismatchCause.StaleStage(UntrustedText.branchDocument('build')),
            new MismatchCause.ExecutorVersion(UntrustedText.manifest('acme'), UntrustedText.branchDocument('1'), UntrustedText.subprocess('2')),
            new MismatchCause.RuleGone(new RuleRef('build', new Signal('needs-revision')))
        ]
    }

    // FR5, FR8 of remove-interactive-console: code 4 is retired. FR18, D15 of
    // add-subscription-limit-gate: membership, not a single exclusion — every exception of the
    // mapping table, the extra cases below, every precondition kind and the fallback land in the
    // scenario's list, so a code outside it (4, 13, 14, or a new one) fails here.
    // Scenario: cli/manual-run / Retired code is never returned
    def "every exit code the mapper returns is one of the scenario's codes"() {
        given:
        List<Throwable> exceptions = MAPPING*.exception + [
            new CloneRefFormatRefusedException('/clones/x', 'reftable', UntrustedText.subprocess('files')),
            new ContainerRuntimeUnavailableException('the Docker runtime is unreachable'),
            new ProviderHoldRefusal('claude', InfrastructureReason.CREDIT, null, ModelScope.ALL),
            new RuntimeException('unexpected')
        ] + OperatorPreconditionRefusalSamples.kinds().collect {
            OperatorPreconditionRefusalSamples.of(it)
        }

        when:
        List<String> outside = exceptions.findAll {
            !(mapper.getExitCode(it) in RUN_EXIT_CODES)
        }
        .collect {
            "${it.class.simpleName} -> ${mapper.getExitCode(it)}".toString()
        }

        then:
        outside == []
    }

    // FR14 of add-sandbox-base-image: a precondition is the operator's configuration, never the
    // generic internal-error fallback it fell into before.
    // Scenario: cli/manual-run / A precondition refusal in run exits 8, never 1
    // The four share code 8 with take; every kind the classifier names (design D22).
    def "a #kind refusal maps to 8, not the fallback 1"() {
        expect:
        mapper.getExitCode(OperatorPreconditionRefusalSamples.of(kind)) == 8

        where:
        kind << OperatorPreconditionRefusalSamples.kinds()
    }

    // D16 of add-tracker-port, FR12 and D7 of add-factory-serve: take and serve compute their code
    // before they throw, and the mapper hands it on unchanged, 0 and the codes of 10 and above included.
    def "getExitCode hands on the code a #exception.class.simpleName carries"() {
        expect:
        mapper.getExitCode(exception) == expectedCode

        where:
        exception | expectedCode
        new TakeExitCodeException(10) | 10
        new TakeExitCodeException(15) | 15
        new TakeExitCodeException(0) | 0
        new ServeExitCodeException(1) | 1
        new ServeExitCodeException(2) | 2
        new ServeExitCodeException(0) | 0
    }

    // FR19, UX5 of model-task-run-aggregate: code 4 belongs to a box removal that left an object,
    // and to no other ending.
    // Scenario: cli/manual-run / Code 4 is a box removal that left an object
    def "UX5: a box removal that left an object maps to 4, whatever number of boxes it left"() {
        expect:
        mapper.getExitCode(new BoxesLeftException(1)) == 4
        mapper.getExitCode(new BoxesLeftException(3)) == 4

        and: 'no other ending of the mapping table takes 4'
        MAPPING.every { it.code != 4 }
        mapper.getExitCode(new RuntimeException('other')) == 1
    }

    // Scenario: cli/manual-run / Each tool failure has its exit code below 10
    def "getExitCode falls back to 1 for an unrecognized Throwable"() {
        expect:
        mapper.getExitCode(new RuntimeException('unexpected')) == 1
        mapper.getExitCode(new IllegalStateException('surprise')) == 1
    }
}
