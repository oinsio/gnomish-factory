package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.killpoint.GateSignalKillPoints
import com.github.oinsio.gnomish.app.killpoint.HumanSignalKillPoints
import com.github.oinsio.gnomish.app.killpoint.SignalRow
import com.github.oinsio.gnomish.app.killpoint.TakeKillPointWorld
import com.github.oinsio.gnomish.app.killpoint.TakeKillPointWorlds
import com.github.oinsio.gnomish.domain.engine.*
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.pipeline.*
import java.time.Instant

/**
 * Identity spec of the single-owner row "{@code TaskState}, transition counts" (design D16 of
 * add-signal-transitions; {@code testing.md}, "Invariant specs across a flow"): a recovered transition
 * counts once (NFR-R2). Each feature runs one flow twice over a real bare origin through the real
 * adapters, once unbroken and once with an instance that dies after the transition's commit and a
 * recovery that dies too, and the counts and the visit are the same. What the branch at origin records
 * is what the status shows and what the next instance's run starts from.
 *
 * <p>A stage's and an arbiter's signal are given by a round that really runs, so their flow is the
 * engine's over the run's own ports ({@link SignalledFlowSpecBase}). A human's signal and an
 * approval arrive through the tracker, so theirs is a real {@code take}.
 */
class TransitionCountIdentitySpec extends SignalledFlowSpecBase implements TakeKillPointWorlds {

    private static final List<String> MEDIA = ['host', 'container']

    // Scenario: pipeline/stage-transitions / The round commit of a signalled pass carries the transition
    def "FR6: on #medium, the commit of a round that passed with a signal records the target, the visit with its rule and source, and both counts"() {
        given:
        answers(SignalSource.STAGE)

        when: 'the instance dies right after that commit'
        instance(medium, new RecordingEventListener(), null, 'box', dyingAfterRound())

        then: 'one commit after the snapshot, at the register and at origin'
        subjectsSince(created).count { it.startsWith('gnomish: round') } == 1
        subjectsSince(created).last().startsWith('gnomish: round build#0')
        originTip() == tip()
        def recorded = stateAt(REGISTER)
        recorded.position() == new Position.AtStage('revise')
        recorded.attempts().last().result() == AttemptRecord.Result.PASSED
        recorded.visit() == new StageVisit(2, VisitOpening.SIGNALLED, Optional.of(new EntryReason(BY_STAGE, SignalSource.STAGE)))
        recorded.transitions().ofRule(BY_STAGE) == 1
        recorded.transitions().task() == 1

        where:
        medium << MEDIA
    }

    def "NFR-R2: on #medium, the signal of the #source counts the same with and without a kill #window"() {
        given: 'the run nothing interrupts'
        answers(source)
        assert instance(medium, new RecordingEventListener(), null, 'box-whole') instanceof TaskOutcome.Completed
        def whole = TransitionCountReadings.counted(clone, TASK, pipeline(), stateAt(REGISTER))
        startOver()
        answers(source)

        when: 'the same run dies in the window, and so does the first recovery'
        instance(medium, new RecordingEventListener(), null, 'box-a', kill.call())
        instance(medium, new RecordingEventListener(), recognise(medium), 'box-b', dyingAtStart(1))
        def outcome = instance(medium, new RecordingEventListener(), recognise(medium), 'box-c')

        then:
        outcome instanceof TaskOutcome.Completed
        originTip() == tip()
        TransitionCountReadings.counted(clone, TASK, pipeline(), stateAt(REGISTER)) == whole
        whole.perRule == [(rule): 1]
        whole.lifetime == 1

        where:
        [
            medium,
            source,
            rule,
            window,
            kill
        ] << [
            MEDIA,
            [
                [
                    SignalSource.STAGE,
                    BY_STAGE,
                    'after the round commit',
                    SignalledFlowSpecBase.&dyingAfterRound
                ],
                [
                    SignalSource.ARBITER,
                    BY_ARBITER,
                    'after the asking round, before the decision',
                    SignalledFlowSpecBase.&dyingAfterRound
                ],
                [
                    SignalSource.ARBITER,
                    BY_ARBITER,
                    'after the decision commit',
                    {
                        -> dyingAtStart(2)
                    }
                ]
            ]
        ].combinations().collect { [it[0]] + it[1] }
    }

    def "NFR-R2: on #medium, #act counts the same with and without a kill after its commit"() {
        given: 'one returned task for each run'
        def whole = returned(medium, 'whole', parked, reply)
        def killed = returned(medium, 'killed', parked, reply)

        when: 'one take, and three takes of which two die as the target is about to run'
        whole.pickUpAfterKill()
        def reached = (0..1).collect { SignalRow.pickUpToTheRound(killed) }
        SignalRow.takeOver(killed)

        then:
        reached == [target] * 2
        def counts = TransitionCountReadings.counted(whole)
        TransitionCountReadings.counted(killed) == counts
        counts.perRule.values() as List == [1]
        counts.lifetime == 1
        counts.visit.reason().get().source() == source

        where:
        [
            medium,
            act,
            parked,
            reply,
            target,
            source
        ] << [
            MEDIA,
            [
                [
                    'the approval of a pending signal',
                    { Closure worldFor ->
                        GateSignalKillPoints.parked(worldFor)
                    },
                    null,
                    'revise',
                    SignalSource.STAGE
                ],
                [
                    'the signal of a human at an escalation',
                    { Closure worldFor ->
                        HumanSignalKillPoints.escalated(worldFor)
                    },
                    HumanSignals.REPLY,
                    'revise-plan',
                    SignalSource.HUMAN
                ],
                [
                    'the signal of a human at a gate',
                    { Closure worldFor ->
                        GateSignalKillPoints.parked(worldFor)
                    },
                    GateReplies.SEND_BACK,
                    'rethink',
                    SignalSource.HUMAN
                ]
            ]
        ].combinations().collect { [it[0]] + it[1] }
    }

    private TakeKillPointWorld returned(String medium, String name, Closure<TakeKillPointWorld> parked, String reply) {
        def world = parked.call { PipelineDefinition law ->
            medium == 'host' ? takeHostWorld(tempDir.resolve(name), law) : takeContainerWorld(tempDir.resolve(name), law)
        }
        if (reply != null) {
            world.trackerHarness.reply(world.ref, reply, Instant.parse('2026-12-28T00:00:00Z'))
        }
        world
    }
}
