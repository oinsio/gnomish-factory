package com.github.oinsio.gnomish.adapter.tracker

import com.github.oinsio.gnomish.app.OperatorPushFixture
import com.github.oinsio.gnomish.app.TwoInstanceTakeFixture
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

/**
 * The identity of design D11 of fix-untruthful-operator-reports, rows "UsageFold.since with the
 * baseline holder" and "RecordedStateRead", on a real repository and real {@code take} pickups:
 * the pickups of one task add up to the totals its tip records, whichever way each pickup ended —
 * parked and returned, killed, crashed on its terminal tracker write, or parked for a quarantined
 * branch. Each pickup is a freshly assembled {@code TakeCommand} ({@link TwoInstanceTakeFixture});
 * the figures are read from the summary lines the pickups logged ({@link PickupSummaryLines}), the
 * tip's totals by the usage walk at the registered commit ({@link PickupUsageWorld#tipTotals}).
 *
 * <p>FR5, FR16 of fix-untruthful-operator-reports.
 */
class PickupUsageIdentitySpec extends Specification implements PickupUsageWorld, OperatorPushFixture {

    @TempDir
    Path tempDir

    def setup() {
        seedReadyTask()
    }

    def cleanup() {
        logs.detach()
    }

    // FR5, D2, D11: the pickups of a returned task add up to the tip; the second names only its own rounds.
    // Scenario: observability/factory-logging / A returned task separates the pickup from the task
    def "FR5: a task parked after two rounds, returned and delivered after three: the pickups add up to the tip"() {
        given: 'a build stage that fails its check twice, then two stages that pass'
        stages(build: failing(2), test: passing(), ship: passing())

        when: 'the first pickup escalates after two rounds, and the human answers and returns the task'
        assert take('instance-a') == 10
        replyAndReturn()
        fixTheBuild()

        and: 'a second pickup delivers it after three more'
        assert take('instance-b') == 0

        then: 'each summary names its own pickup and the task as it stood'
        def lines = summaries()
        lines*.outcome == ['awaitingHuman', 'delivered']
        lines*.pickupRounds == [2, 3]
        lines*.taskRounds == [2, 5]
        lines*.pickupTokens == [rounds(2), rounds(3)]
        lines*.taskTokens == [rounds(2), rounds(5)]

        and: 'the pickups add up to the totals the tip records'
        assertAddUp(lines)
    }

    // FR16, D14: a quarantine arm's result carries the recorded state, so the task's rounds are named.
    // Scenario: observability/factory-logging / A quarantined task keeps its recorded figures
    def "FR16: a task with three recorded rounds parked for a quarantined branch names them as the task's"() {
        given: 'a task escalated after three rounds, an operator commit pushed onto its branch, the task returned'
        stages(build: failing(3))
        assert take('instance-a') == 10
        pushedByOperator(tempDir, tempDir.resolve('origin.git'), 'gnomish/PROJ-1')
        harness.returnToReady(REF)

        when: 'a second pickup meets the foreign range and parks the task for a human before any engine run'
        def exit = take('instance-b')

        then:
        exit == 13
        def lines = summaries()
        lines*.outcome == [
            'awaitingHuman',
            'awaitingHuman'
        ]

        and: 'the quarantined pickup spent nothing, and names the task\'s three recorded rounds and their tokens'
        lines[1].stage == 'build'
        lines[1].pickupRounds == 0
        lines[1].pickupTokens == [:]
        lines[1].taskRounds == 3
        lines[1].taskTokens == rounds(3)

        and: 'the pickups add up to the totals the tip records'
        assertAddUp(lines)
    }

    // FR5, D2, NG8: a killed pickup writes no line; the next pickup's baseline already holds its round.
    def "FR5: a pickup after one killed after a round names only its own rounds, the killed round the task's"() {
        given: 'two stages that pass, and a pickup killed after recording one round at the first'
        stages(build: passing(), test: passing())
        killedAfterOneRound(REF, 'build', MODEL)

        when: 'a later pickup takes the returned task and delivers it after two rounds'
        def exit = take('instance-b')

        then: 'its line names its own two rounds, and the task\'s three with the killed round\'s tokens'
        exit == 0
        def lines = summaries()
        lines.size() == 1
        lines[0].pickupRounds == 2
        lines[0].pickupTokens == rounds(2)
        lines[0].taskRounds == 3
        def killed = [(MODEL): [
                KILLED_ROUND.input(),
                KILLED_ROUND.output(),
                KILLED_ROUND.cacheCreation(),
                KILLED_ROUND.cacheRead()
            ]]
        lines[0].taskTokens == PickupSummaryLines.sum([rounds(2), killed])
        lines[0].taskTokens == PickupSummaryLines.tokensOf(tipTotals())
    }

    // FR16, D14: the crash arm's result carries the recorded state, so a crashed pickup's rounds are its own.
    def "FR16: a pickup that crashes on its terminal tracker write after two rounds, and a later one that records one, add up"() {
        given: 'a build stage that fails its check twice, and parks at a checkpoint once it passes'
        stages(build: failing(2, 'manual'), ship: passing())

        when: 'the first pickup escalates after two rounds and its terminal tracker write fails: the abort protocol ends it'
        trackerFactory = new FixedTrackerAdapterFactory({
            new TerminalWriteCrashTracker(inMemory)
        })
        def first = take('instance-a')
        trackerFactory = new FixedTrackerAdapterFactory({ inMemory })

        and: 'the next pickup lands the park the crash left pending, running no engine'
        def second = take('instance-b')

        and: 'the human answers and returns the task, and a later pickup records one round and parks at the checkpoint'
        replyAndReturn()
        fixTheBuild()
        def third = take('instance-c')

        then:
        [first, second, third] == [12, 10, 11]
        def lines = summaries()
        lines*.outcome == [
            'aborted',
            'awaitingHuman',
            'awaitingHuman'
        ]

        and: 'the crashed pickup names the stage the branch records and its own two rounds, which are the task\'s'
        lines[0].stage == 'build'
        lines[0].pickupRounds == 2
        lines[0].pickupTokens == rounds(2)
        lines[0].taskRounds == 2

        and: 'the pickup that only landed the park spent nothing; the later one names its one round and the task\'s three'
        lines[1].pickupRounds == 0
        lines*.taskRounds.drop(1) == [2, 3]
        lines[2].pickupRounds == 1
        lines[2].pickupTokens == rounds(1)

        and: 'the pickups add up to the totals the tip records'
        assertAddUp(lines)
    }
}
