package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.CheckRouting
import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedCheckRounds
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.AttemptDelivery
import com.github.oinsio.gnomish.domain.engine.port.DecisionRound
import com.github.oinsio.gnomish.domain.engine.port.GatedRound
import com.github.oinsio.gnomish.domain.engine.port.RoundEnd
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskProbe
import com.github.oinsio.gnomish.domain.engine.port.VerifyChainEnd
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.pendingkey.PendingKey
import java.time.Duration

/**
 * FR8, FR10 of add-subscription-limit-gate, design D18: a round that goes pending after its start is
 * asked once, before the start, and told at its final result — the terminal answer of its last poll —
 * at the same site; a pending round an earlier pickup started, which this pickup only polls, asks
 * nothing and is told nothing. The stage round and a polled check alike.
 */
class RoundGatePendingSpec extends PendingTransformRoundSpecBase {

    def gate = new RecordingRoundGate()

    private TaskOutcome gatedRun(StageDefinition stage, TaskState state, RoundIdentity identity) {
        def described = new DescribedExecutors(ExecutorVersions.none(), ExecutorCredentialNames.none(), ['remote'] as Set)
        def ports = new EnginePorts(CheckRouting.of(executor, checks, new ScriptedCheckRounds(), checks),
                listener, persistence, VirtualTimeEquipment.on(clock, sleeper), AttemptDelivery.assumedDelivered(),
                described, identity, BOUNDS, VerifyChainEnd.unscoped(), RuntimeDiskProbe.noRuntime(), DecisionRound.none(), gate)
        new Engine().run(new PipelineDefinition('1', new AutonomyLimits(5), [stage]), CONTEXT, state, new FakeWorkspace(), ports)
    }

    private RoundIdentity identity(RoundToken restored = null) {
        [takeToken: {
                Optional.of(TOKEN)
            }, pendingToken: {
                Optional.ofNullable(restored)
            }] as RoundIdentity
    }

    def "D18: a stage round that went pending is asked once and told the terminal answer of its last poll"() {
        given:
        def done = completed()
        executor.scripted << pending('job-42') << pending('job-42') << done
        checks.scripted << new Verdict.Pass(null, [])

        when:
        def outcome = gatedRun(STAGE, StartStates.at('build'), identity())

        then:
        outcome instanceof TaskOutcome.Completed
        gate.shape() == [
            'Stage',
            'told Executed',
            'Check',
            'told Executed'
        ]
        gate.log[0][1] == new GatedRound.Stage('remote', STAGE.executor())
        (gate.log[1][2] as RoundEnd.Executed).result().is(done)
    }

    def "D18: a pending round this pickup only polls asks nothing and is told nothing; its check still asks"() {
        given: 'the round an earlier pickup started, recorded under the token the cell was restored with'
        executor.scripted << completed()
        checks.scripted << new Verdict.Pass(null, [])
        def recorded = new PendingPollRecord(PendingSubject.ROUND, 0, TOKEN, new PendingKey('job-42'), clock.instant(), [])

        when:
        gatedRun(STAGE, StartStates.at('build').withPendingPolls([recorded]), identity(TOKEN))

        then:
        gate.shape() == ['Check', 'told Executed']
    }

    def "D18: a polled check that went pending is asked once and told its terminal answer"() {
        given:
        def check = VerifyChecks.external('ci', 'github-actions', Duration.ofMinutes(1), Duration.ofHours(1), VerifyCheck.TimeoutClass.QUALITY)
        def stage = new StageDefinition('build', 'purpose', [], [], STAGE.executor(), 'instructions.md', [check],
        new AutonomyLimits(2), STAGE.advancement())
        executor.scripted << completed()
        checks.scripted << ScriptedCheckRounds.pending('ci-1') << new Verdict.Pass(null, [])

        when:
        def outcome = gatedRun(stage, StartStates.at('build'), identity())

        then:
        outcome instanceof TaskOutcome.Completed
        gate.shape() == [
            'Stage',
            'told Executed',
            'Check',
            'told Executed'
        ]
        checks.calls.size() == 2
        (gate.log[3][2] as RoundEnd.Executed).result().status() instanceof ExecutionResult.Completed
    }
}
