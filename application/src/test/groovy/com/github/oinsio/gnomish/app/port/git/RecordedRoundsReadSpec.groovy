package com.github.oinsio.gnomish.app.port.git

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.domain.engine.AttemptRecord
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.Stop
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.AttemptRecords
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification

/**
 * FR24 of harden-verification-integrity: the tracker reports' read of a task's recorded rounds —
 * the usage walk's history handed on as {@link RecordedRounds}, every round in the order the walk
 * met it, and every history that cannot be read named as unavailable with its reason and one WARN,
 * never thrown at the report.
 */
class RecordedRoundsReadSpec extends Specification {

    private static final Path CLONE = Path.of('/tmp/clone')

    TaskStoreGit store = Mock()

    private static AttemptRecord round(String stage, int number) {
        AttemptRecords.identified('T-1', stage, AttemptRecords.TOKEN, number, AttemptRecord.Result.PASSED, Instant.EPOCH,
                [], ExecutorUsage.none(), [], Stop.none())
    }

    def "FR24: the rounds are the walk's rows, oldest first, read in the clone for the task"() {
        given:
        def rounds = [
            round('implement', 0),
            round('implement', 1),
            round('review', 0)
        ]

        when:
        def logs = LogCaptureSupport.capture(RecordedRoundsRead, Level.WARN) {
            def read = new RecordedRoundsRead(store).read(CLONE, 'T-1')
            assert read.rounds() == rounds
            assert read.unavailableReason().isEmpty()
        }

        then:
        1 * store.usageHistory(CLONE, 'T-1') >> new UsageHistoryResult.Found(rounds.collect {
            new UsageRow(it)
        },
        UsageSnapshot.EMPTY)
        logs.isEmpty()
    }

    // Scenario: tracker/tracker-take / An unreadable round history is said, not hidden
    def "FR24: #history is unavailable with its reason and one WARN naming the task"() {
        given:
        store.usageHistory(CLONE, 'T-1') >> { answer.call() }
        RecordedRounds read = null

        when:
        def logs = LogCaptureSupport.capture(RecordedRoundsRead, Level.WARN) {
            read = new RecordedRoundsRead(store).read(CLONE, 'T-1')
        }

        then:
        read.rounds().isEmpty()
        read.unavailableReason().get().forLog() == reason
        logs.size() == 1
        logs[0].level == Level.WARN
        logs[0].formattedMessage.startsWith(OperatorEvent.TRACKER_REPORT_ROUNDS_UNAVAILABLE.head())
        logs[0].formattedMessage.contains('T-1')
        logs[0].formattedMessage.endsWith(reason)
        (logs[0].throwableProxy != null) == thrown

        where:
        history | answer || reason | thrown
        'a task with no branch' | {
            new UsageHistoryResult.NotFound()
        } || 'no task branch was found in the clone' | false
        'a branch with no register' | {
            new UsageHistoryResult.Unregistered()
        } || 'no factory register names a commit of the task branch' | false
        'a history git cannot read' | {
            throw new BranchTipUnavailableException('refs/x', 'log', 'killed')
        } || "the task branch's history could not be read (BranchTipUnavailableException)" | true
    }
}
