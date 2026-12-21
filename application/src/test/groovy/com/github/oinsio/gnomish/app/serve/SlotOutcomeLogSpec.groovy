package com.github.oinsio.gnomish.app.serve

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.take.DaemonConditionKind
import com.github.oinsio.gnomish.app.take.ProviderHeldSample
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.app.take.TaskSummaryAssembler
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ExecutorVersions
import com.github.oinsio.gnomish.domain.engine.Position
import com.github.oinsio.gnomish.domain.engine.TaskState
import com.github.oinsio.gnomish.domain.engine.UsageSnapshot
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.logtext.ShutdownPhase
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.status.AnchorLog
import com.github.oinsio.gnomish.status.PickupHolder
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import org.slf4j.LoggerFactory
import spock.lang.Specification

/**
 * What a finished slot tells the operator: the per-outcome detail line, the canonical summary,
 * and the crash boundary's classification. Extracted from {@code TakeSlotRunner} together with
 * {@link SlotOutcomeLog} itself, which is what lets these decisions be asserted in this module
 * rather than only through :bootstrap's integration suite.
 *
 * FR3, FR9 of harden-logging-observability.
 */
class SlotOutcomeLogSpec extends Specification {

    static final def LOGGER = LoggerFactory.getLogger(SlotOutcomeLogSpec)

    def outcomeLog = new SlotOutcomeLog(LOGGER, new TaskSummaryAssembler(new PickupHolder()))
    def ref = new TaskRef('task-7')

    def cleanup() {
        ShutdownPhase.reset()
    }

    // FR3: one outcome, one level-bearing line — every variant that also produces a summary states
    // its detail at DEBUG, so the summary is the only line carrying the level.
    def "the detail line of a summarized outcome is DEBUG and names the variant's own free text"() {
        given:
        def capture = LogCaptureSupport.attach(SlotOutcomeLogSpec, Level.DEBUG)

        when:
        outcomeLog.detail(ref, result)

        then:
        capture.list.size() == 1
        capture.list[0].level == Level.DEBUG
        capture.list[0].formattedMessage.contains('task task-7')
        capture.list[0].formattedMessage.contains(detail)

        cleanup:
        capture.detach()

        where:
        result || detail
        new TakeResult.Delivered(state(), 'shipped it') || 'shipped it'
        new TakeResult.AwaitingHuman(state(), ParkReason.ESCALATION, 'stuck here') || 'stuck here'
        new TakeResult.Aborted(state(), UntrustedText.subprocess('clone failed')) || 'clone failed'
        new TakeResult.Revoked(state(), UntrustedText.tracker('claim taken')) || 'claim taken'
        new TakeResult.EmptyQueue() || 'empty-queue'
    }

    // FR3: Skipped keeps its WARN because no summary is written for it — nothing ran, yet an
    // operator still wants to know the slot declined the task.
    def "a skipped task is the one detail line that stays at WARN"() {
        given:
        def capture = LogCaptureSupport.attach(SlotOutcomeLogSpec)

        when:
        outcomeLog.detail(ref, new TakeResult.Skipped(UntrustedText.tracker('lost claim race')))

        then:
        capture.list.size() == 1
        capture.list[0].level == Level.WARN
        capture.list[0].formattedMessage.startsWith(OperatorEvent.SLOT_SKIPPED.head())
        capture.list[0].formattedMessage.contains('lost claim race')

        cleanup:
        capture.detach()
    }

    // "One failure, one log" (.claude/rules/logging.md): a released claim is already stated at WARN
    // by the layer that decided to release it (FreshClaimBaseBinding / ResumeLawBinding) and by the
    // remote outage gate's own transition line, so the slot's detail line is DEBUG and carries no
    // code — GF144 is retired. Skipped, which no other layer announces, keeps its WARN.
    // Scenario: serve/factory-serve / The outage release is its own outcome kind
    def "a released-for-infrastructure task is DEBUG detail, not a second WARN for the same fault"() {
        given:
        def capture = LogCaptureSupport.attach(SlotOutcomeLogSpec, Level.DEBUG)

        when:
        outcomeLog.detail(ref, new TakeResult.InfrastructureUnavailable(UntrustedText.subprocess('origin never answered')))

        then:
        capture.list.size() == 1
        capture.list[0].level == Level.DEBUG
        capture.list[0].formattedMessage.contains('origin never answered')

        cleanup:
        capture.detach()
    }

    // FR14, D19 of add-sandbox-base-image: under serve the daemon condition writes the one opening
    // WARN, so the slot's detail line for a precondition is DEBUG, naming the kind and the fix.
    def "a released-on-precondition task is DEBUG detail naming the kind and the fix"() {
        given:
        def capture = LogCaptureSupport.attach(SlotOutcomeLogSpec, Level.DEBUG)

        when:
        outcomeLog.detail(ref, new TakeResult.OperatorPreconditionUnmet(UntrustedText.factory('Task PROJ-9 claim released: re-clone on reftable'), DaemonConditionKind.CLONE_REF_FORMAT))

        then:
        capture.list.size() == 1
        capture.list[0].level == Level.DEBUG
        capture.list[0].formattedMessage ==
                'slot for task task-7 released on operator precondition CLONE_REF_FORMAT: Task PROJ-9 claim released: re-clone on reftable'

        cleanup:
        capture.detach()
    }

    // FR14, D4 of add-subscription-limit-gate: under serve the feed's held line is the operator's
    // (NFR-O1), so the slot's detail line for a provider hold is DEBUG, naming the executor.
    def "a released-on-hold task is DEBUG detail naming the executor and the hold"() {
        given:
        def capture = LogCaptureSupport.attach(SlotOutcomeLogSpec, Level.DEBUG)

        when:
        outcomeLog.detail(ref, ProviderHeldSample.held())

        then:
        capture.list.size() == 1
        capture.list[0].level == Level.DEBUG
        capture.list[0].formattedMessage ==
                "slot for task task-7 released on a provider hold of executor 'claude': " + ProviderHeldSample.REASON

        cleanup:
        capture.detach()
    }

    // FR3: the canonical summary is emitted for every outcome that ran, at the level the outcome
    // warrants — and for the two that never ran, not at all.
    def "summarize writes one summary line for an outcome that ran"() {
        given:
        def capture = LogCaptureSupport.attach(AnchorLog)

        when:
        outcomeLog.summarize(ref, new TakeResult.Delivered(state(), 'shipped it'), Duration.ofSeconds(90))

        then:
        capture.list.size() == 1
        capture.list[0].level == Level.INFO
        capture.list[0].formattedMessage.contains('task summary: outcome=')

        cleanup:
        capture.detach()
    }

    def "summarize writes nothing for a result that never ran"() {
        given:
        def capture = LogCaptureSupport.attach(AnchorLog)

        when:
        outcomeLog.summarize(ref, result, Duration.ofSeconds(1))

        then:
        capture.list.isEmpty()

        cleanup:
        capture.detach()

        where:
        result << [
            new TakeResult.EmptyQueue(),
            new TakeResult.Skipped(UntrustedText.tracker('lost claim race')),
            new TakeResult.InfrastructureUnavailable(UntrustedText.subprocess('origin never answered')),
            new TakeResult.OperatorPreconditionUnmet(UntrustedText.factory('Task PROJ-9 claim released: re-clone on reftable'), DaemonConditionKind.CLONE_REF_FORMAT),
            // FR14, D4 of add-subscription-limit-gate: the held round was not recorded, no summary
            ProviderHeldSample.held()
        ]
    }

    // FR9: outside the shutdown phase an uncaught crash is an ERROR carrying its full stack.
    def "a crash outside the shutdown phase is an ERROR with its stack"() {
        given:
        def capture = LogCaptureSupport.attach(SlotOutcomeLogSpec)
        def crash = new IllegalStateException('boom')

        when:
        outcomeLog.crashed(ref, crash, Duration.ofSeconds(5))

        then:
        capture.list.size() == 1
        capture.list[0].level == Level.ERROR
        capture.list[0].formattedMessage.startsWith(OperatorEvent.SLOT_CRASHED_UNCAUGHT.head())
        capture.list[0].formattedMessage.contains('crashed uncaught')
        capture.list[0].throwableProxy.message == 'boom'

        cleanup:
        capture.detach()
    }

    // FR9: a slot dying because the daemon is stopping is not a fault of the slot's — one WARN
    // naming the exception type, and no stack, since the stack would describe the stop.
    // Scenario: serve/factory-serve / Shutdown-caused death is not an alarm
    def "a crash during the shutdown phase is a WARN naming the type and carrying no stack"() {
        given:
        def capture = LogCaptureSupport.attach(SlotOutcomeLogSpec)
        ShutdownPhase.begin()

        when:
        outcomeLog.crashed(ref, new InterruptedException('interrupted'), Duration.ofSeconds(5))

        then:
        capture.list.size() == 1
        capture.list[0].level == Level.WARN
        capture.list[0].formattedMessage.startsWith(OperatorEvent.SLOT_STOPPED_BY_SHUTDOWN.head())
        capture.list[0].formattedMessage.contains('stopped by the daemon shutdown (InterruptedException)')
        capture.list[0].throwableProxy == null

        cleanup:
        capture.detach()
    }

    // FR3: a task leaving through the crash boundary still gets its one summary — the grep story
    // must not simply stop — and it claims only the outcome and the wall time.
    def "a crash still writes the one summary, claiming only the outcome and the wall time"() {
        given:
        def capture = LogCaptureSupport.attach(AnchorLog)

        when:
        outcomeLog.crashed(ref, new IllegalStateException('boom'), Duration.ofSeconds(42))

        then:
        capture.list.size() == 1
        capture.list[0].level == Level.WARN
        def rendered = capture.list[0].formattedMessage
        rendered.contains('outcome=aborted')
        rendered.contains('wall=42 s')
        and: 'nothing the crash destroyed is claimed: no stage, no attempts, no token totals'
        rendered.contains('stage=none')
        rendered.contains('stageAttempts=0')
        rendered.contains('tokens=unreported')

        cleanup:
        capture.detach()
    }

    private static TaskState state() {
        StartStates.inFirstVisit(new Position.AtStage('build'), 1, [], UsageSnapshot.EMPTY, ExecutorVersions.none())
    }
}
