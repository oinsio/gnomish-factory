package com.github.oinsio.gnomish.adapter.agent.program

import com.github.oinsio.gnomish.app.port.agent.RoundEnvironmentSource
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.port.DiskHeadroom
import com.github.oinsio.gnomish.domain.engine.port.DiskThresholds
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskRefusedException
import com.github.oinsio.gnomish.sandbox.DenialRead
import com.github.oinsio.gnomish.sandbox.TaskExecutionEnvironment
import java.nio.file.Path
import spock.lang.Specification

/**
 * {@link ProgramStageExecutor}'s catch-all passes a run-ending refusal through by its supertype (FR4,
 * D3 of add-subscription-limit-gate): met inside the round, the refusal leaves the executor as itself,
 * never as the round's {@code failed/infrastructure}; every other throw keeps that classification.
 */
class ProgramStageExecutorRefusalSpec extends Specification {

    static RuntimeDiskRefusedException refusal() {
        new RuntimeDiskRefusedException(new DiskHeadroom(1, 1000, 1, 1000, DiskThresholds.DEFAULTS))
    }

    private ProgramStageExecutor executor(RuntimeException thrownInRound, RoundEnvironmentSource.Round round) {
        def factory = Stub(RoundExecutorFactory) {
            name() >> 'acme'
            subject() >> ProgramFailures.Subject.PROGRAM
            request(_) >> ProgramFixtures.request()
            opened(_, _) >> { throw thrownInRound }
        }
        new ProgramStageExecutor(factory, Stub(RoundEnvironmentSource) {
            openRound(_) >> round
        })
    }

    private RoundEnvironmentSource.Round round() {
        Mock(RoundEnvironmentSource.Round) {
            environment() >> Stub(TaskExecutionEnvironment) {
                readDenials() >> new DenialRead([], Optional.empty())
            }
        }
    }

    // FR4, D3: the round's catch-all rethrows the supertype before it classifies anything
    def "FR4: a run-ending refusal met in the round leaves the executor as itself, not as the round's failure"() {
        given:
        def refused = refusal()

        when:
        executor(refused, round()).execute(ProgramFixtures.round(Path.of('.')))

        then:
        def thrown = thrown(RuntimeDiskRefusedException)
        thrown.is(refused)
    }

    // FR4, D3: every other throw in the round keeps its classification
    def "FR4: any other throw in the round stays the round's failed/infrastructure, the round discarded"() {
        given:
        def round = round()

        when:
        def result = executor(new IllegalStateException('request refused'), round)
                .execute(ProgramFixtures.round(Path.of('.')))

        then:
        1 * round.discard()
        def failed = result.status() as ExecutionResult.Failed
        failed.failureClass() == ExecutionResult.FailureClass.INFRASTRUCTURE
        failed.reason().contains('request refused')
    }
}
