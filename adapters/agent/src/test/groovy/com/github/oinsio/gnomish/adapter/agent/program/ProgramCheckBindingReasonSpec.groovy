package com.github.oinsio.gnomish.adapter.agent.program

import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentUnavailableException
import com.github.oinsio.gnomish.app.port.check.CheckEnvironmentUnavailableException.Unavailability
import com.github.oinsio.gnomish.app.port.check.FreshBoxSource
import com.github.oinsio.gnomish.app.workspace.DirectoryWorkspace
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.port.AttemptCommitWorkspace
import com.github.oinsio.gnomish.domain.pipeline.ExecutorDeclaration
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.executorcontract.FailureClass
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.executorcontract.Role
import com.github.oinsio.gnomish.executorcontract.Usage
import com.github.oinsio.gnomish.testfixtures.standin.StandIn

/**
 * FR11 of add-decision-arbiter (design D13): a {@code program} check binding, {@link
 * ProgramCheckBinding}, names the reason of a request it cannot place, by the one split of {@link
 * CheckEnvironmentUnavailableException#reasonOf}: only a box the container runtime could not create
 * is an {@code environment} failure, everything else — a failed self-check, a law that could not be
 * sealed, a failure the source did not type, a working copy that names no attempt commit — is
 * {@code refused}. Split from {@code ProgramCheckBindingSpec} for the file-size cap.
 */
class ProgramCheckBindingReasonSpec extends ProgramPollSpecBase {

    private ProgramCheckBinding binding(FreshBoxSource boxes) {
        def declaration = new ExecutorDeclaration(ProgramFixtures.NAME, ExecutorDeclaration.Type.PROGRAM,
                [
                    StandIn.executor('reference').toString()
                ], [:], [], [])
        new ProgramCheckBinding(new DescribedProgram(declaration, ProgramFixtures.describe([]), []),
        ProgramFixtures.equipment(stderrParent), runs, boxes)
    }

    def "a box the source cannot give for #why answers failed/infrastructure with the reason #reason"() {
        given:
        FreshBoxSource boxes = { String commit, List<String> egress ->
            throw failure
        } as FreshBoxSource

        when:
        def result = binding(boxes).bind(CheckRef.of(0, VerifyChecks.command('lint')), {
            -> 'abc'
        } as AttemptCommitWorkspace)
        .executor().start(deferred(Role.VERDICT))

        then:
        result.failureClass() == FailureClass.INFRASTRUCTURE
        result.infrastructureReason() == reason
        // FR12, D14 as amended 2026-12-07: no request reached the executor, so nothing was spent
        result.usage() == Usage.knownZero()

        where:
        why | failure || reason
        'a box the runtime could not create' | unavailable(Unavailability.BOX_NOT_CREATED) || InfrastructureReason.ENVIRONMENT
        'a failed self-check' | unavailable(Unavailability.SELF_CHECK_FAILED) || InfrastructureReason.REFUSED
        'a law that could not be sealed' | unavailable(Unavailability.LAW_NOT_SEALED) || InfrastructureReason.REFUSED
        'a failure the source did not type' | new IllegalStateException('docker died') || InfrastructureReason.REFUSED
    }

    def "a working copy that names no attempt commit is refused"() {
        when:
        def result = binding(Stub(FreshBoxSource)).bind(CheckRef.of(0, VerifyChecks.command('lint')),
                new DirectoryWorkspace(repo)).executor().start(deferred(Role.VERDICT))

        then:
        result.infrastructureReason() == InfrastructureReason.REFUSED
        // D14 as amended 2026-12-07: a refusal before the box keeps ABSENT; it is never issued again
        result.usage() == Usage.absent()
    }

    private static CheckEnvironmentUnavailableException unavailable(Unavailability unavailability) {
        new CheckEnvironmentUnavailableException(unavailability, 'check box could not be materialized')
    }
}
