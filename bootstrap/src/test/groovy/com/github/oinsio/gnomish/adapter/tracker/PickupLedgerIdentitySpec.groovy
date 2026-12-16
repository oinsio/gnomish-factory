package com.github.oinsio.gnomish.adapter.tracker

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.TaskGitFixture
import com.github.oinsio.gnomish.app.take.RecordedStateRead
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import spock.lang.Specification
import spock.lang.TempDir
import spock.lang.Timeout

/**
 * The ledger half of the identity of design D11 of fix-untruthful-operator-reports, row "UsageFold.since
 * with the baseline holder": on a real repository, each pickup a real {@code serve --drain} pass
 * ({@link PickupLedgerWorld}), the {@code taskOutcome} lines the real {@code LedgerJsonMapper} wrote
 * separate the pickup from the task, and the pickups add up to the totals the tip records — parked
 * and returned, after a killed pickup, after a runner crash the abort protocol ended. The log half
 * of the same identity, over {@code take}, is {@link PickupUsageIdentitySpec}.
 *
 * <p>FR5, FR6, FR16 of fix-untruthful-operator-reports.
 */
@Timeout(300)
class PickupLedgerIdentitySpec extends Specification implements PickupLedgerWorld {

    @TempDir
    Path tempDir

    def setup() {
        seedReadyTask()
        // The lines are read from the ledger, not the log: only the state read's warning is watched.
        logs.detach()
        logs = LogCaptureSupport.attach(RecordedStateRead, Level.WARN)
    }

    def cleanup() {
        logs.detach()
    }

    // FR5, FR6, D2: the second line names only its own rounds, the task's five, and the two add up.
    // Scenario: observability/serve-observability / Two pickups of one task add up to the task
    def "FR6: a task parked after two rounds and delivered by a later pickup after three: the lines add up to the task"() {
        given: 'a build stage that fails its check twice, then two stages that pass'
        stages(build: failing(2), test: passing(), ship: passing())

        when: 'the first pickup parks the task after two rounds; the human answers and returns it'
        def first = drain('daemon-a')
        replyAndReturn()
        fixTheBuild()

        and: 'a later pickup delivers it after three more'
        def second = drain('daemon-b')

        then:
        def lines = first + second
        lines*.get('outcome')*.asText() == ['awaitingHuman', 'delivered']
        lines*.get('pickupRounds')*.asInt() == [2, 3]
        lines[1].get('taskRounds').asInt() == 5
        tokens(lines[0], 'pickupTokensByModel') == rounds(2)
        tokens(lines[1], 'pickupTokensByModel') == rounds(3)
        PickupSummaryLines.sum(lines.collect {
            tokens(it, 'pickupTokensByModel')
        }) == tokens(lines[1], 'taskTokensByModel')

        and: 'the pickups add up to the totals the tip records'
        assertLedgerAddsUp(lines)
    }

    // FR5, D2, NG8: a killed pickup writes no line; the later one's baseline already holds its round.
    // Scenario: observability/serve-observability / A pickup after a killed one does not claim its rounds
    def "FR6: a pickup after one killed after a round records two more and parks: it names its two, the task three"() {
        given: 'a build stage that passes and a test stage that fails its one attempt, and a pickup killed after one round'
        stages(build: passing(), test: failing(1))
        killedAfterOneRound(REF, 'build', MODEL)

        when: 'a later pickup takes the returned task, records two rounds and parks it'
        def lines = drain('daemon-b')

        then:
        lines.size() == 1
        lines[0].get('outcome').asText() == 'awaitingHuman'
        lines[0].get('pickupRounds').asInt() == 2
        lines[0].get('taskRounds').asInt() == 3
        tokens(lines[0], 'pickupTokensByModel') == rounds(2)
        tokens(lines[0], 'taskTokensByModel') == PickupSummaryLines.tokensOf(tipTotals())
    }

    // FR16, D14: the crash arm's result carries the recorded state, so the crashed pickup's rounds are its own.
    // Scenario: observability/serve-observability / A crash the abort protocol ends keeps the recorded rounds
    def "FR16: a pickup that crashes on its terminal write after two rounds, and a later one that records one and parks, add up"() {
        given: 'a build stage that fails its check twice, and parks at a checkpoint once it passes'
        stages(build: failing(2, 'manual'), ship: passing())

        when: 'the first pickup records two rounds and its terminal tracker write fails: the abort protocol ends it'
        trackerFactory = new FixedTrackerAdapterFactory({
            new TerminalWriteCrashTracker(inMemory)
        })
        def first = drain('daemon-a', defaultBackoff())
        trackerFactory = new FixedTrackerAdapterFactory({ inMemory })

        and: 'the next pickup lands the park the crash left pending, running no engine'
        def landing = drain('daemon-b')

        and: 'the human answers and returns the task, and a later pickup records one round and parks at the checkpoint'
        replyAndReturn()
        fixTheBuild()
        def later = drain('daemon-c')

        then: 'the crashed pickup names the stage the branch records and its own two rounds'
        def lines = first + landing + later
        lines*.get('outcome')*.asText() == [
            'aborted',
            'awaitingHuman',
            'awaitingHuman'
        ]
        lines[0].get('stage').asText() == 'build'
        lines[0].get('pickupRounds').asInt() == 2

        and: 'the pickup that only landed the park spent nothing; the later one names its one round and the task\'s three'
        lines[1].get('pickupRounds').asInt() == 0
        tokens(lines[1], 'pickupTokensByModel') == [:]
        lines[2].get('pickupRounds').asInt() == 1
        lines[2].get('taskRounds').asInt() == 3
        PickupSummaryLines.sum([lines[0], lines[2]].collect {
            tokens(it, 'pickupTokensByModel')
        }) == tokens(lines[2], 'taskTokensByModel')

        and: 'the pickups add up to the totals the tip records'
        assertLedgerAddsUp(lines)
    }

    // FR16, D14: a crash arm whose read of the recorded state was cut off still leaves its line, claiming nothing.
    // Scenario: observability/serve-observability / A result with no readable state still leaves a line
    def "FR16: a runner crash whose read of the recorded state is cut off leaves one aborted line with no stage and zero usage"() {
        given: 'a build stage that fails its check twice, a tracker whose terminal write fails, a state read that is cut off'
        stages(build: failing(2))
        trackerFactory = new FixedTrackerAdapterFactory({
            new TerminalWriteCrashTracker(inMemory)
        })

        when:
        def lines = drain('daemon-a', defaultBackoff(), CutOffStateReadStore.over(TaskGitFixture.real(), projectDir))

        then: 'one aborted line, with a null stage, zero usage for the pickup and the task, and the slot\'s wall time'
        lines.size() == 1
        lines[0].get('outcome').asText() == 'aborted'
        lines[0].get('stage').isNull()
        lines[0].get('stageAttempts').asInt() == 0
        lines[0].get('pickupRounds').asInt() == 0
        lines[0].get('pickupTokensByModel').isEmpty()
        lines[0].get('taskRounds').asInt() == 0
        lines[0].get('taskTokensByModel').isEmpty()
        lines[0].get('wallMillis').asLong() ==
                Duration.between(Instant.parse(lines[0].get('startedAt').asText()), Instant.parse(lines[0].get('finishedAt').asText())).toMillis()

        and: 'the cut-off read was reported'
        logs.list.any {
            it.formattedMessage.startsWith(OperatorEvent.SUMMARY_STATE_UNREADABLE.head())
        }
    }
}
