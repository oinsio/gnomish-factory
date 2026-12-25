package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.CheckRouting
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedCheckRounds
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.port.GatedRound
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition

/**
 * FR8, NFR-C1 of add-subscription-limit-gate, design D19: the stage site ({@code TransformRound}) asks
 * its executor, before the round port, whether the round's {@code start} is answered from the record
 * — a resumed verification — and such a {@code start} is executed with no admission and told nothing,
 * so a gate that refuses every stage round cannot hold it. The checks that follow ask like any round,
 * and the next stage round, which the record does not answer, is asked and refused.
 */
class RoundGateRecordSpec extends DecisionTransitionSpecBase {

    def gate = new RecordingRoundGate()

    /** The stage chain: it answers attempt {@link #recordedAttempt} from the record, asked without consuming anything. */
    def recording = new ScriptedExecutor() {
        @Override
        boolean answersFromRecord(StageExecutor.Request request) {
            request.attempt() == recordedAttempt
        }
    }

    int recordedAttempt = 0

    private TaskOutcome gatedRun(StageDefinition stage) {
        def base = ports()
        def ports = new EnginePorts(CheckRouting.of(recording, builtinRunner, new ScriptedCheckRounds(), new ScriptedCheckRounds()),
                listener, persistence, base.time(), base.attemptDelivery(), base.describedExecutors(), base.roundIdentity(),
                base.pendingBounds(), base.chainEnd(), base.diskProbe(), arbiter, gate)
        new Engine().run(pipeline(stage), CONTEXT, StartStates.at(stage.name()), WORKSPACE, ports)
    }

    def setup() {
        gate.refusing = { GatedRound round ->
            round instanceof GatedRound.Stage
        }
    }

    def "D19: a start answered from the record is executed with no admission and told nothing, under a gate refusing every stage round"() {
        given:
        recording.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])

        when:
        def outcome = gatedRun(stage('plan', null))

        then: 'the round ran through its executor, and only its check was asked and told'
        outcome instanceof TaskOutcome.Completed
        recording.requests*.attempt() == [0]
        gate.shape() == ['Check', 'told Executed']
    }

    def "D19: after a failed resumed verification the next stage round is asked, and refused"() {
        given:
        recording.scripted << completed()
        builtinRunner.scripted << new Verdict.Fail([])

        when:
        gatedRun(stage('plan', null))

        then:
        thrown(RecordingRoundGate.Refused)
        recording.requests*.attempt() == [0]
        gate.shape() == [
            'Check',
            'told Executed',
            'Stage'
        ]
    }

    def "D19: a start the record does not answer is asked and told as any round"() {
        given:
        recordedAttempt = -1
        gate.refusing = { GatedRound round -> false }
        recording.scripted << completed()
        builtinRunner.scripted << new Verdict.Pass(null, [])

        when:
        gatedRun(stage('plan', null))

        then:
        gate.shape() == [
            'Stage',
            'told Executed',
            'Check',
            'told Executed'
        ]
    }
}
