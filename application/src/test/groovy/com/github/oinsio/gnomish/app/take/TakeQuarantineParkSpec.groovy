package com.github.oinsio.gnomish.app.take

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.RunOrder
import com.github.oinsio.gnomish.app.TakeOrder
import com.github.oinsio.gnomish.app.branch.BranchQuarantineException
import com.github.oinsio.gnomish.app.branch.BranchQuarantineReport
import com.github.oinsio.gnomish.app.port.git.SampleBoundaryViolation
import com.github.oinsio.gnomish.app.port.tracker.*
import com.github.oinsio.gnomish.domain.branch.BranchShape
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.pipeline.*
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.nio.file.Path
import java.time.Instant
import spock.lang.Specification
/**
 * TakeQuarantinePark: a branch classifying to a non-recoverable shape parks the task for a human on
 * the FIRST classification, with the diagnosis in the report, spending no attempt of the unified
 * recovery accounting — no recordAbort, no crash loop.
 *
 * FR15, NFR-O2, UX2 of harden-task-branch-contract.
 */
class TakeQuarantineParkSpec extends Specification {

    private static final TaskRef REF = new TaskRef('PROJ-1')
    private static final InstanceId INSTANCE = new InstanceId('gnomish', 'ab12cd')

    private Tracker tracker = Mock()

    /** The state the task branch records: two rounds, at a stage past the pipeline's first. */
    private static final TaskState RECORDED = RecordedStateFixtures.twoRoundsAtReview('PROJ-1')
    private List<Object> reads = []
    private TakeQuarantinePark park = new TakeQuarantinePark(RecordedStateFixtures.answering(RECORDED, reads))

    private static PipelineDefinition pipeline() {
        def stage = new StageDefinition(
                'build', 'purpose', [], [],
                new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
                'instructions.md', [],
                new AutonomyLimits(3), AdvancementMode.AUTO)
        new PipelineDefinition('1', new AutonomyLimits(3), [stage])
    }

    private TakeOrder order(TrackerTask task) {
        new TakeOrder(new RunOrder(Path.of('/tmp/clone'), null, pipeline(), false),
                task, tracker, INSTANCE)
    }

    private static TrackerTask claimedTask(AbortFacts facts) {
        new TrackerTask(
                REF, new TaskSnapshot('PROJ-1', UntrustedText.tracker('title'), UntrustedText.tracker('body')),
                new TrackerTaskState.Working(INSTANCE.value()), facts, false)
    }

    private static BranchQuarantineException quarantine(BranchShape shape) {
        new BranchQuarantineException('PROJ-1', shape)
    }

    // FR15: the park happens on the first classification and burns no cycle — recordAbort is never
    // called, so the task never returns to Ready to be claimed and re-classified identically
    // Scenario: lifecycle/task-branch-contract / Non-recoverable shape parks once with a diagnosis
    def "parks INFRA with the diagnosis and records no abort"() {
        given: 'a task with three attempts already on record, one of them a failed repair'
        def facts = new AbortFacts(3, Instant.parse('2026-08-20T10:00:00Z'), 1)
        def logs = LogCaptureSupport.attach(TakeQuarantinePark)

        when:
        def result = park.onQuarantine(
                order(claimedTask(facts)),
                quarantine(new BranchShape.UnsupportedVersion('state.json', 9, 1)))

        then: 'the task parks with the diagnosis and the accounting it already had'
        1 * tracker.park(REF, ParkReason.INFRA, { String report ->
            report.contains('state.json') && report.contains('9') && report.contains('spent none')
        })

        and: 'no attempt is spent doing it'
        0 * tracker.recordAbort(*_)

        and: 'FR16 of fix-untruthful-operator-reports (D14): the run stops for a human with the state the branch records'
        result instanceof TakeResult.AwaitingHuman
        def parked = result as TakeResult.AwaitingHuman
        parked.reason() == ParkReason.INFRA
        parked.report().contains('state.json')
        parked.finalState() == RECORDED
        reads == [
            [
                Path.of('/tmp/clone'),
                'PROJ-1'
            ]
        ]

        and: 'FR15 of harden-logging-observability: the quarantine is a coded ERROR naming the task'
        def event = logs.list.find {
            it.formattedMessage.startsWith(OperatorEvent.TASK_QUARANTINED.head())
        }
        event != null
        event.level == Level.ERROR
        event.formattedMessage.contains('PROJ-1')

        cleanup:
        logs.detach()
    }

    // UX2 of model-task-run-aggregate (design D3 as amended 2026-12-20): a delivered task whose
    //     record cannot be read parks once with the report's delivered form, and no abort.
    def "UX2: a delivered task whose record cannot be read parks INFRA with the delivered report and records no abort"() {
        given:
        def facts = AbortFacts.none()
        def shape = new BranchShape.UnsupportedVersion('task.json', 1, 2)
        def logs = LogCaptureSupport.attach(TakeQuarantinePark)

        when:
        def result = park.onQuarantine(order(claimedTask(facts)), BranchQuarantineException.ofDeliveredRecord('PROJ-1', shape))

        then: 'the park carries the delivered form, word for word'
        1 * tracker.park(REF, ParkReason.INFRA, BranchQuarantineReport.ofDelivered('PROJ-1', shape, facts))
        0 * tracker.recordAbort(*_)
        (result as TakeResult.AwaitingHuman).report() == BranchQuarantineReport.ofDelivered('PROJ-1', shape, facts)

        and: 'through the same coded ERROR'
        logs.list.any {
            it.formattedMessage.startsWith(OperatorEvent.TASK_QUARANTINED.head()) && it.level == Level.ERROR
        }

        cleanup:
        logs.detach()
    }

    // FR23 of harden-verification-integrity (design D28 rule 4): a boundary violation raised by a
    //     resume's lifecycle commit or its salvage parks once with the violation's own sentence as
    //     the diagnosis, the accounting quoted and untouched, through the same coded ERROR.
    def "FR23: a boundary violation parks INFRA with its own sentence and records no abort"() {
        given:
        def facts = new AbortFacts(2, Instant.parse('2026-08-20T10:00:00Z'), 0)
        def merge = 'c' * 40
        def logs = LogCaptureSupport.attach(TakeQuarantinePark)

        when:
        def result = park.onViolation(
                order(claimedTask(facts)), SampleBoundaryViolation.mergeFromOrigin('PROJ-1', merge))

        then: 'the report quotes the violation, the accounting as it stands, and the way out'
        1 * tracker.park(REF, ParkReason.INFRA, { String report ->
            report.contains(merge) && report.contains('not admitted by this clone') &&
            report.contains('consumed so far: 2') && report.contains('spent none') &&
            report.contains('gnomish take PROJ-1 --discard-work')
        })
        0 * tracker.recordAbort(*_)

        and:
        def parked = result as TakeResult.AwaitingHuman
        parked.reason() == ParkReason.INFRA
        parked.report().contains(merge)
        parked.finalState() == RECORDED
        reads == [
            [
                Path.of('/tmp/clone'),
                'PROJ-1'
            ]
        ]

        and:
        def event = logs.list.find {
            it.formattedMessage.startsWith(OperatorEvent.TASK_QUARANTINED.head())
        }
        event.level == Level.ERROR
        event.formattedMessage.contains('PROJ-1')

        cleanup:
        logs.detach()
    }

    // NFR-R2: a tracker that cannot be written to must not turn the quarantine into an escaping
    // exception — the run has decided to stop for a human, and the report travels back in the result
    def "a park failure does not propagate and still returns AwaitingHuman(INFRA)"() {
        given:
        tracker.park(*_) >> {
            throw new RuntimeException('tracker unreachable')
        }
        def logs = LogCaptureSupport.attach(TakeQuarantinePark)

        when:
        def result = park.onQuarantine(
                order(claimedTask(AbortFacts.none())),
                quarantine(new BranchShape.Corrupt('task.json: bad json')))

        then:
        noExceptionThrown()
        result instanceof TakeResult.AwaitingHuman
        (result as TakeResult.AwaitingHuman).report().contains('task.json')

        and: 'FR15: the tracker never learned the task is parked, so the swallow leaves a coded ERROR'
        def event = logs.list.find {
            it.formattedMessage.startsWith(OperatorEvent.QUARANTINE_PARK_FAILED.head())
        }
        event != null
        event.level == Level.ERROR
        event.formattedMessage.contains('PROJ-1')

        cleanup:
        logs.detach()
    }

    // FR16 of fix-untruthful-operator-reports (D14): the read runs before the park, so a tracker that
    // dies at the park cannot cost the result its state; a branch with no state parks with none.
    def "FR16: the recorded state is read before the park, and a branch with none parks with none"() {
        given:
        List<String> steps = []
        def stateless = new TakeQuarantinePark(new RecordedStateRead(
                        [readRecordedState: { Path clone, String taskId ->
                                steps << 'read'
                                Optional.empty()
                            }] as com.github.oinsio.gnomish.app.port.git.TaskStoreGit))
        tracker.park(*_) >> {
            steps << 'park'
        }

        when:
        def result = stateless.onQuarantine(order(claimedTask(AbortFacts.none())),
                quarantine(new BranchShape.Corrupt('task.json: bad json')))

        then:
        steps == ['read', 'park']
        (result as TakeResult.AwaitingHuman).finalState() == null
    }
}
