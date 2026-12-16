package com.github.oinsio.gnomish.status

import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.EngineEvent
import com.github.oinsio.gnomish.domain.engine.EscalationReport
import com.github.oinsio.gnomish.domain.engine.FinalContextFixture
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.TaskOutcome
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageCost
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import spock.lang.Specification

/**
 * PickupHolder: the per-task holder of a pickup's engine facts (design D3 of
 * fix-untruthful-operator-reports) — the totals of the first RunStarted after the pickup's start,
 * the escalation report of TaskFinished, cleared at the pickup's start, read without consuming.
 *
 * FR5, FR8 of fix-untruthful-operator-reports.
 */
class PickupHolderSpec extends Specification {

    private static final String TASK = 'github:o/r#1'
    private static final String OTHER = 'github:o/r#2'

    private final PickupHolder holder = new PickupHolder()

    private static UsageSnapshot totals(int rounds) {
        new UsageSnapshot([:], UsageCost.NONE, rounds, null)
    }

    private static EngineEvent.RunStarted runStarted(String taskId, int rounds) {
        new EngineEvent.RunStarted(taskId, new Position.AtStage('implement'), rounds, totals(rounds))
    }

    private static EngineEvent.TaskFinished escalated(String taskId, EscalationReport report) {
        new EngineEvent.TaskFinished(taskId,
                new TaskOutcome.Escalated(TaskState.atStageStart('implement'), FinalContextFixture.ANY, report))
    }

    private static EngineEvent.TaskFinished completed(String taskId) {
        new EngineEvent.TaskFinished(taskId,
                new TaskOutcome.Completed(TaskState.atStageStart('implement'), FinalContextFixture.ANY))
    }

    // FR5, D2: a task with no entry had no engine run in this pickup — its baseline is the
    //     task's totals at the result (before == after), and it has no escalation.
    def "a task with no entry reads as a pickup with no engine run"() {
        expect:
        holder.baseline(TASK, totals(4)) == new PickupBaseline(totals(4))
        holder.baseline(TASK, totals(4)) == PickupBaseline.noEngineRun(totals(4))
        holder.escalation(TASK).isEmpty()
    }

    // FR5: the baseline is the totals the pickup's first RunStarted carried.
    def "the first RunStarted of a pickup records the baseline"() {
        when:
        holder.pickupStarted(TASK)
        holder.onEvent(runStarted(TASK, 2))

        then:
        holder.baseline(TASK, totals(5)) == new PickupBaseline(totals(2))
        holder.escalation(TASK).isEmpty()
    }

    // FR5, D3: a second RunStarted in one pickup keeps the first baseline.
    def "a second RunStarted in one pickup keeps the first baseline"() {
        when:
        holder.pickupStarted(TASK)
        holder.onEvent(runStarted(TASK, 2))
        holder.onEvent(escalated(TASK, new EscalationReport.AttemptsExhausted(3)))
        holder.onEvent(runStarted(TASK, 3))

        then:
        holder.baseline(TASK, totals(5)) == new PickupBaseline(totals(2))
        holder.escalation(TASK) == Optional.of(new EscalationReport.AttemptsExhausted(3))
    }

    // FR8, D7: the escalation report of TaskFinished is kept; a later run ending otherwise clears it.
    def "TaskFinished records the escalation report, and a later non-escalated finish clears it"() {
        given:
        def report = new EscalationReport.AttemptsExhausted(3)
        holder.pickupStarted(TASK)
        holder.onEvent(runStarted(TASK, 1))

        when:
        holder.onEvent(escalated(TASK, report))

        then:
        holder.escalation(TASK) == Optional.of(report)
        holder.baseline(TASK, totals(4)) == new PickupBaseline(totals(1))

        when:
        holder.onEvent(completed(TASK))

        then:
        holder.escalation(TASK).isEmpty()
        holder.baseline(TASK, totals(4)) == new PickupBaseline(totals(1))
    }

    // FR8: a TaskFinished with no run start records the report and leaves the baseline absent.
    def "a TaskFinished with no RunStarted keeps no baseline"() {
        when:
        holder.onEvent(escalated(TASK, new EscalationReport.AttemptsExhausted(2)))

        then:
        holder.baseline(TASK, totals(6)) == PickupBaseline.noEngineRun(totals(6))
        holder.escalation(TASK) == Optional.of(new EscalationReport.AttemptsExhausted(2))

        when: 'a run then starts in the same pickup'
        holder.onEvent(runStarted(TASK, 6))

        then: 'its totals become the baseline, the report stands'
        holder.baseline(TASK, totals(7)) == new PickupBaseline(totals(6))
        holder.escalation(TASK) == Optional.of(new EscalationReport.AttemptsExhausted(2))
    }

    // FR5, D3: the readers do not consume — the log line and the ledger line read the same facts.
    def "reading does not consume the entry"() {
        given:
        holder.pickupStarted(TASK)
        holder.onEvent(runStarted(TASK, 2))
        holder.onEvent(escalated(TASK, new EscalationReport.AttemptsExhausted(3)))

        expect:
        (1..3).every {
            holder.baseline(TASK, totals(5)) == new PickupBaseline(totals(2))
        }
        (1..3).every { holder.escalation(TASK).isPresent() }
    }

    // FR5, Risks of D3: two pickups of one task id in one process — the second pickup's start
    //     drops the first's facts, so its baseline is its own first run start.
    def "two pickups of one task id each get their own baseline"() {
        when: 'the first pickup parks after two rounds'
        holder.pickupStarted(TASK)
        holder.onEvent(runStarted(TASK, 0))
        holder.onEvent(escalated(TASK, new EscalationReport.AttemptsExhausted(2)))

        then:
        holder.baseline(TASK, totals(2)) == new PickupBaseline(totals(0))
        holder.escalation(TASK).isPresent()

        when: 'the second pickup starts: nothing of the first survives'
        holder.pickupStarted(TASK)

        then:
        holder.baseline(TASK, totals(2)) == PickupBaseline.noEngineRun(totals(2))
        holder.escalation(TASK).isEmpty()

        when: 'its engine starts from the totals the first pickup left and delivers'
        holder.onEvent(runStarted(TASK, 2))
        holder.onEvent(completed(TASK))

        then:
        holder.baseline(TASK, totals(5)) == new PickupBaseline(totals(2))
        holder.escalation(TASK).isEmpty()
    }

    // FR5: entries are per task id — one task's pickup start and events leave another's alone.
    def "entries are kept per task id"() {
        given:
        holder.onEvent(runStarted(TASK, 1))
        holder.onEvent(runStarted(OTHER, 7))

        when:
        holder.pickupStarted(TASK)

        then:
        holder.baseline(TASK, totals(3)) == PickupBaseline.noEngineRun(totals(3))
        holder.baseline(OTHER, totals(9)) == new PickupBaseline(totals(7))
    }

    // FR5: events that carry neither fact are ignored.
    def "other events change nothing"() {
        given:
        holder.onEvent(runStarted(TASK, 1))

        when:
        holder.onEvent(new EngineEvent.CheckStarted(new AttemptKey(TASK, 'build', 1),
                new CheckRef(0, UntrustedText.manifest('builtin:files_exist'))))

        then:
        holder.baseline(TASK, totals(3)) == new PickupBaseline(totals(1))
        holder.escalation(TASK).isEmpty()
    }

    // FR5, D12: the pickup's start, the engine's events and the read run on three threads; the
    //     order is made by latches, not by scheduling, and the reader sees what the engine wrote.
    def "a start, the engine's events and a read on different threads"() {
        given:
        def started = new CountDownLatch(1)
        def written = new CountDownLatch(1)
        def read = new PickupBaseline[1]
        def report = new Optional[1]
        holder.onEvent(runStarted(TASK, 9)) // a stale entry the pickup's start must drop

        when:
        def starter = Thread.ofVirtual().start {
            holder.pickupStarted(TASK)
            started.countDown()
        }
        def engine = Thread.ofVirtual().start {
            assert started.await(10, TimeUnit.SECONDS)
            holder.onEvent(runStarted(TASK, 2))
            holder.onEvent(escalated(TASK, new EscalationReport.AttemptsExhausted(3)))
            written.countDown()
        }
        def reader = Thread.ofVirtual().start {
            assert written.await(10, TimeUnit.SECONDS)
            read[0] = holder.baseline(TASK, totals(5))
            report[0] = holder.escalation(TASK)
        }
        [starter, engine, reader].each {
            assert it.join(Duration.ofSeconds(10))
        }

        then:
        read[0] == new PickupBaseline(totals(2))
        report[0] == Optional.of(new EscalationReport.AttemptsExhausted(3))
    }
}
