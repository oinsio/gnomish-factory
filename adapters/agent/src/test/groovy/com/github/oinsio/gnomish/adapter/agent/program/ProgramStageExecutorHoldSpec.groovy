package com.github.oinsio.gnomish.adapter.agent.program

import com.github.oinsio.gnomish.adapter.law.PipelineLaw
import com.github.oinsio.gnomish.app.port.agent.RoundEnvironmentSource
import com.github.oinsio.gnomish.app.port.agent.TerminalClose
import com.github.oinsio.gnomish.app.port.run.ProviderHoldRefusal
import com.github.oinsio.gnomish.domain.engine.ModelScope
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.sandbox.environment.HostTaskExecutionEnvironment
import com.github.oinsio.gnomish.subprocess.ProcessLaunch
import com.github.oinsio.gnomish.testfixtures.TestChildEnvironment
import com.github.oinsio.gnomish.testfixtures.standin.StandIn
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir

/**
 * {@link ProgramStageExecutor} takes a provider hold from the one mapping (FR4, D3 of
 * add-subscription-limit-gate): a stage round whose program answers a {@code quota} hold leaves the
 * executor as the run's {@link ProviderHoldRefusal}, raised only after the round was closed through the
 * round source — so the refusal leaves no round open, and the round is never handed to the engine as a
 * failure. The program is the {@code run-as} stand-in answering the {@code quota-hold} result.
 */
class ProgramStageExecutorHoldSpec extends Specification {

    @TempDir
    Path workspace

    @TempDir
    Path stderrParent

    @TempDir
    Path links

    HostTaskExecutionEnvironment host

    def setup() {
        host = new HostTaskExecutionEnvironment(
                workspace, new VirtualClock(), TestChildEnvironment.hostAllowlist(), ProcessLaunch.grouped())
        host.materialize('gnomish/TASK-7', null)
    }

    def cleanup() {
        host.dispose()
    }

    // FR4, D3: the stage round's caller takes the refusal from the mapping, after the round's close
    def "FR4: a stage round answering a quota hold is closed through its source, then leaves as the refusal"() {
        given:
        def round = Mock(RoundEnvironmentSource.Round) {
            environment() >> host
        }
        def rounds = Stub(RoundEnvironmentSource) {
            openRound(_) >> round
        }
        def described = new DescribedProgram(ProgramFixtures.declaration(
                        [
                            StandIn.link(links.resolve('quota-hold'), 'run-as').toString()
                        ]), ProgramFixtures.describe(), ['ACME_API_KEY'])
        def executor = new ProgramStageExecutor(new ProgramExecutorFactory(PipelineLaw.ofContent(['instructions.md': 'build it\n']),
        described, ProgramFixtures.equipment(stderrParent), new PendingRuns()), rounds)

        when:
        executor.execute(ProgramFixtures.round(workspace))

        then: 'the round is closed as unverifiable, never discarded'
        1 * round.closeRound(TerminalClose.UNVERIFIABLE)
        0 * round.discard()

        and: 'the refusal names the program, the hold and what it covers'
        def refused = thrown(ProviderHoldRefusal)
        refused.executor() == ProgramFixtures.NAME
        refused.reason() == InfrastructureReason.QUOTA
        refused.resetsAt() == Instant.ofEpochSecond(1_800_000_000L)
        refused.scope() == new ModelScope(['opus'])
    }
}
