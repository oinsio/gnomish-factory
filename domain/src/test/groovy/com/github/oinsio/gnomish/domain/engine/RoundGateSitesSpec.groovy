package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.port.GatedRound
import com.github.oinsio.gnomish.domain.engine.port.RoundEnd
import com.github.oinsio.gnomish.domain.engine.port.RoundGate
import com.github.oinsio.gnomish.domain.pipeline.BuiltInExecutors
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition

/**
 * FR8, FR10 of add-subscription-limit-gate, design D18: the engine asks its round port before each of
 * the three calls that start an executor — the stage round, an executor check, the consult — with the
 * round's kind, executor name and block, and tells it that round's final result with the admission it
 * was given. A refusal leaves the executor unstarted and the round unrecorded, and ends the run.
 */
class RoundGateSitesSpec extends DecisionTransitionSpecBase {

    def gate = new RecordingRoundGate()

    EnginePorts gated() {
        def base = ports()
        new EnginePorts(base.executor(), listener, persistence, base.time(), base.attemptDelivery(), base.describedExecutors(),
                base.roundIdentity(), base.pendingBounds(), base.chainEnd(), base.diskProbe(), arbiter, gate)
    }

    TaskOutcome runGated(StageDefinition stage) {
        new Engine().run(pipeline(stage), CONTEXT, StartStates.at(stage.name()), WORKSPACE, gated())
    }

    def "D18: a stage round, its consult and its check are each asked before the start and told their result"() {
        given: 'a round that asks the arbiter, is answered, and then completes and passes its check'
        def stage = stage('plan')
        def asking = asks()
        def done = completed()
        executor.scripted << asking << done
        builtinRunner.scripted << new Verdict.Pass(null, [])
        def answer = decided()
        arbiter.outcomes << answer

        when:
        def outcome = runGated(stage)

        then:
        outcome instanceof TaskOutcome.Completed
        gate.shape() == [
            'Stage',
            'told Executed',
            'Consult',
            'told Consulted',
            'Stage',
            'told Executed',
            'Check',
            'told Executed'
        ]

        and: 'each round is named by its registry entry and handed with its own block'
        gate.log[0][1] == new GatedRound.Stage(BuiltInExecutors.CLAUDE, stage.executor())
        gate.log[2][1] == new GatedRound.Consult(BuiltInExecutors.CLAUDE, DECISIONS.executor())
        gate.log[6][1] == new GatedRound.Check(BuiltInExecutors.FILES_EXIST, stage.verify()[0])

        and: 'each is told its own final result, with the admission it was asked under'
        gate.log[1][1] == 1 && (gate.log[1][2] as RoundEnd.Executed).result().is(asking)
        gate.log[3][1] == 2 && (gate.log[3][2] as RoundEnd.Consulted).outcome().is(answer)
        gate.log[5][1] == 3 && (gate.log[5][2] as RoundEnd.Executed).result().is(done)
        gate.log[7][1] == 4 && (gate.log[7][2] as RoundEnd.Executed).result().status() instanceof ExecutionResult.Completed
    }

    def "D7: a refused stage round starts no executor, records nothing and ends the run on the refusal"() {
        given:
        gate.refusing = { GatedRound round ->
            round instanceof GatedRound.Stage
        }
        executor.scripted << completed()

        when:
        runGated(stage('plan'))

        then:
        thrown(RecordingRoundGate.Refused)
        executor.requests.isEmpty()
        persistence.entries.isEmpty()
        gate.shape() == ['Stage']
    }

    // FR7, FR8 of add-subscription-limit-gate: the gate is asked before every round, so a condition
    // that comes into force while a slot is between two rounds stops the next one — the slot's run
    // ends on the refusal, which the slot maps to its provider-hold result (RoundGateFlowSpec, exit 17).
    // Scenario: serve/factory-serve / A working slot stops before its next covered round
    def "D7: a condition that comes into force between two stage rounds refuses the second, which starts no executor"() {
        given: 'the first round completes and fails its check; the condition comes into force after it'
        def stageAsks = 0
        gate.refusing = { GatedRound round ->
            round instanceof GatedRound.Stage && ++stageAsks == 2
        }
        executor.scripted << completed() << completed()
        builtinRunner.scripted << new Verdict.Fail([
            new Finding('red test', null, null)
        ])

        when:
        runGated(stage('plan', null))

        then: 'the run ends on the refusal, and the executor was started for the first round only'
        thrown(RecordingRoundGate.Refused)
        executor.requests.size() == 1
        gate.shape() == [
            'Stage',
            'told Executed',
            'Check',
            'told Executed',
            'Stage'
        ]
    }

    // Scenario: pipeline/stage-engine / A judge check on a held model is not started
    def "D7: a refused check starts no check executor and records no round"() {
        given:
        gate.refusing = { GatedRound round ->
            round instanceof GatedRound.Check
        }
        executor.scripted << completed()

        when:
        runGated(stage('plan', null))

        then:
        thrown(RecordingRoundGate.Refused)
        builtinRunner.calls.isEmpty()
        persistence.entries.isEmpty()
        gate.shape() == [
            'Stage',
            'told Executed',
            'Check'
        ]
    }

    def "D7: a refused consult asks no arbiter and is no consult that could not be consulted"() {
        given:
        gate.refusing = { GatedRound round ->
            round instanceof GatedRound.Consult
        }
        executor.scripted << asks()

        when:
        runGated(stage('plan'))

        then:
        thrown(RecordingRoundGate.Refused)
        arbiter.consults.isEmpty()
        persistence.entries.isEmpty()
        gate.shape() == [
            'Stage',
            'told Executed',
            'Consult'
        ]
    }

    def "NFR-R2: a consult that throws is told as the consult that could not be consulted"() {
        given:
        executor.scripted << asks()
        arbiter.outcomes << new IllegalStateException('the arbiter broke')

        when:
        runGated(stage('plan'))

        then:
        (gate.log[3][2] as RoundEnd.Consulted).outcome() instanceof ConsultOutcome.CannotConsult
    }

    def "D18: the port's own no-op is the default of the shorter constructors, and admits every round with nothing read"() {
        expect:
        ports().roundGate().is(RoundGate.none())
        RoundGate.none().admit(new GatedRound.Stage('claude', stage('plan').executor())).is(RoundGate.Admission.NONE)

        when:
        RoundGate.none().told(RoundGate.Admission.NONE, new RoundEnd.Executed(completed()))

        then:
        noExceptionThrown()
    }
}
