package com.github.oinsio.gnomish.app

import ch.qos.logback.classic.Level
import com.github.oinsio.gnomish.app.port.git.BasePin
import com.github.oinsio.gnomish.app.port.git.BaseRefKind
import com.github.oinsio.gnomish.app.port.pipeline.BoundTaskTier
import com.github.oinsio.gnomish.app.port.tracker.InstanceId
import com.github.oinsio.gnomish.app.port.tracker.ParkReason
import com.github.oinsio.gnomish.app.port.tracker.TaskRef
import com.github.oinsio.gnomish.app.port.tracker.Tracker
import com.github.oinsio.gnomish.app.take.TakeResult
import com.github.oinsio.gnomish.baseref.BaseRule
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ConfigError
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.LoadOutcome
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.gitobjects.ObjectId
import com.github.oinsio.gnomish.operatorevent.OperatorEvent
import com.github.oinsio.gnomish.testfixtures.logging.LogCaptureSupport
import java.nio.file.Path
import java.nio.file.Paths
import spock.lang.Specification

/**
 * TaskTierLaw: the per-task law read of a fresh claim (FR13, UX5, design D14 of
 * add-base-ref-resolution). A base whose {@code .gnomish/} fails to load parks its task instead of
 * binding it — deterministic, so neither a claim-release retry loop nor a burned stage attempt is
 * appropriate; the park is {@link ParkReason#INFRA} (a pipeline problem needing a human fix and a
 * bare retry), never {@link ParkReason#ESCALATION} (which promises a decision reply this path never
 * consumes).
 */
class TaskTierLawSpec extends Specification {

    private static final TaskRef REF = new TaskRef('PROJ-1')
    private static final InstanceId INSTANCE = new InstanceId('gnomish', 'ab12cd')
    private static final Path ROOT = Paths.get('/repo')
    private static final ObjectId LAW_COMMIT = new ObjectId('a' * 40)

    // F99: production binds the law at the refreshed commit and holds the resolved ref name only in
    // the pin — the fixture mirrors that, so a report that took its base ref from the binding names
    // the SHA and fails here.
    private static final LawBinding BINDING = LawBinding.atRevision(ROOT, LAW_COMMIT.hex())
    private static final FreshClaimBaseBinding.Bound BASE = new FreshClaimBaseBinding.Bound(
    BINDING, new BasePin('release/1.18', BaseRefKind.BRANCH, BaseRule.DESIGNATOR))

    private RunAssembly assembly = Mock()
    private Tracker tracker = Mock()

    private static PipelineDefinition pipeline() {
        def stage = new StageDefinition(
                'build', 'purpose', [], [],
                new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'model-x', [:]),
                'instructions.md', [],
                new AutonomyLimits(3), AdvancementMode.AUTO)
        new PipelineDefinition('1', new AutonomyLimits(3), [stage])
    }

    // FR13, D14, FR15: a task tier that loads cleanly binds the task to the peeled law commit
    // itself — kept typed, so the branch's start point, the frozen law and the pin are one SHA by
    // construction and no string revision survives to be resolved a second time — and never parks.
    // Scenario: pipeline/pipeline-config / The task tier binds from the base's law commit
    def "binds to the peeled law commit when the task tier loads cleanly"() {
        given:
        def binding = BINDING
        def definition = pipeline()

        when:
        def outcome = TaskTierLaw.bind(assembly, BASE, TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE, pipeline()))

        then:
        1 * assembly.bindTaskTier(binding) >> new BoundTaskTier(new LoadOutcome.Loaded(definition), LAW_COMMIT)

        and:
        outcome instanceof TaskTierLaw.Bound
        def bound = outcome as TaskTierLaw.Bound
        bound.definition() == definition
        bound.lawCommit() == LAW_COMMIT
        bound.lawBinding() == LawBinding.atCommit(ROOT, LAW_COMMIT)

        and: 'a clean load never touches the tracker'
        0 * tracker.park(*_)
        0 * tracker.recordAbort(*_)
        0 * tracker.release(*_)
    }

    // FR13, UX5, D14: a base that fails to load parks the task with a report naming the ref, the
    // law commit and every located error — INFRA, not ESCALATION, since fixing .gnomish/ and
    // returning the task needs no decision reply.
    // Scenario: pipeline/pipeline-config / A broken base's report names its law commit and burns no attempt
    def "parks INFRA with a report naming the ref, law commit and located errors on a load error"() {
        given:
        def binding = BINDING
        def errors = [
            new ConfigError('stage.yaml', 'mechanism.executor', 'unknown executor \'foo\'')
        ]
        def logs = LogCaptureSupport.attach(TaskTierLaw)

        when:
        def outcome = TaskTierLaw.bind(assembly, BASE, TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE, pipeline()))

        then:
        1 * assembly.bindTaskTier(binding) >> new BoundTaskTier(new LoadOutcome.Invalid(errors), LAW_COMMIT)

        and:
        1 * tracker.park(REF, ParkReason.INFRA, { String report ->
            report.contains('PROJ-1') &&
            report.contains('Base ref: release/1.18\n') &&
            report.contains('Law commit: ' + LAW_COMMIT.hex()) &&
            report.contains('unknown executor')
        })

        and: 'no attempt is burned and no claim released — the failure is deterministic'
        0 * tracker.recordAbort(*_)
        0 * tracker.release(*_)

        and:
        outcome instanceof TaskTierLaw.Parked
        def result = (outcome as TaskTierLaw.Parked).result()
        result instanceof TakeResult.AwaitingHuman
        def awaiting = result as TakeResult.AwaitingHuman
        awaiting.reason() == ParkReason.INFRA
        awaiting.finalState() == StartStates.at('build')
        awaiting.report().contains(LAW_COMMIT.hex())

        and: 'FR13 of harden-logging-observability: the invalid base law is a coded ERROR naming the task'
        def event = logs.list.find {
            it.formattedMessage.startsWith(OperatorEvent.TASK_BASE_LAW_INVALID.head())
        }
        event != null
        event.level == Level.ERROR
        event.formattedMessage.contains('PROJ-1')
        event.formattedMessage.contains('at base release/1.18 (law commit ' + LAW_COMMIT.hex() + ')')

        cleanup:
        logs.detach()
    }

    // NFR-R2: a tracker that cannot be written to must not turn the classified stop into an
    // escaping exception — the task still parks, and the failed write itself is a coded ERROR.
    def "a park failure is swallowed, logs GF133, and still returns AwaitingHuman(INFRA)"() {
        given:
        def binding = BINDING
        def errors = [
            new ConfigError('stage.yaml', 'mechanism.executor', 'unknown executor \'foo\'')
        ]
        assembly.bindTaskTier(binding) >> new BoundTaskTier(new LoadOutcome.Invalid(errors), LAW_COMMIT)
        tracker.park(*_) >> {
            throw new RuntimeException('tracker unreachable')
        }
        def logs = LogCaptureSupport.attach(TaskTierLaw)

        when:
        def outcome = TaskTierLaw.bind(assembly, BASE, TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE, pipeline()))

        then:
        noExceptionThrown()
        outcome instanceof TaskTierLaw.Parked
        def result = (outcome as TaskTierLaw.Parked).result()
        result instanceof TakeResult.AwaitingHuman
        (result as TakeResult.AwaitingHuman).reason() == ParkReason.INFRA

        and: 'the tracker never learned the task is parked, so the swallow leaves a coded ERROR'
        def event = logs.list.find {
            it.formattedMessage.startsWith(OperatorEvent.BASE_LAW_PARK_FAILED.head())
        }
        event != null
        event.level == Level.ERROR
        event.formattedMessage.contains('PROJ-1')

        cleanup:
        logs.detach()
    }

    // FR4, FR13, UX1 of define-executor-contract (design D5, as revised 2026-10-31): a law the
    // describe preflight refused parks its task as an invalid base law does — INFRA, no abort, no
    // release — at the state the task stands at, with a report naming the law and every error.
    def "a law the describe preflight refused parks INFRA at the task's state, with one coded ERROR"() {
        given:
        def errors = [
            new ConfigError('config.yaml', 'executors.acme.program',
            "executor 'acme' cannot be described (configuration error): describe exited 3")
        ]
        def state = StartStates.at('review')
        def logs = LogCaptureSupport.attach(TaskTierLaw)

        when:
        def result = TaskTierLaw.parkUndescribed(
                BINDING, errors, TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE, pipeline()), state)

        then:
        1 * tracker.park(REF, ParkReason.INFRA, { String report ->
            report.startsWith('Task PROJ-1 is parked: an executor its pipeline law declares could not be described.\n'
            + 'Law: ' + LAW_COMMIT.hex() + '\nLocated errors (1):\n')
            && report.contains("config.yaml: executors.acme.program: executor 'acme' cannot be described")
            && report.contains("Fix the executor's program or its declaration in .gnomish/ and return the task to work.")
        })
        0 * tracker.recordAbort(*_)
        0 * tracker.release(*_)

        and:
        result instanceof TakeResult.AwaitingHuman
        (result as TakeResult.AwaitingHuman).reason() == ParkReason.INFRA
        (result as TakeResult.AwaitingHuman).finalState() == state

        and: 'the park is one coded ERROR naming the task, the law and the count'
        def event = logs.list.find {
            it.formattedMessage.startsWith(OperatorEvent.TASK_LAW_UNDESCRIBED.head())
        }
        event.level == Level.ERROR
        event.formattedMessage.contains('parking task PROJ-1: the pipeline law at ' + LAW_COMMIT.hex()
                + ' failed its describe preflight with 1 located error(s)')

        cleanup:
        logs.detach()
    }

    // D14: a genuine I/O fault reading the law is an infra-shaped fault the caller's crash arm
    // classifies — never a validation problem this class parks on its own.
    def "an I/O fault reading the law propagates as UncheckedIOException and is never parked"() {
        given:
        assembly.bindTaskTier(binding) >> {
            throw new IOException('git objects unreadable')
        }
        def base = new FreshClaimBaseBinding.Bound(binding, BASE.pin())

        when:
        TaskTierLaw.bind(assembly, base, TrackerTaskFixtures.orderFor(REF, tracker, INSTANCE, pipeline()))

        then: 'the fault names what the law was read at'
        def fault = thrown(UncheckedIOException)
        fault.message == 'cannot read the pipeline law at ' + named

        and: 'an unreadable law is never classified as a config problem to park'
        0 * tracker.park(*_)
        0 * tracker.recordAbort(*_)
        0 * tracker.release(*_)

        where:
        binding | named
        BINDING | LAW_COMMIT.hex()
        LawBinding.atRef(ROOT, 'refs/heads/main') | 'refs/heads/main'
    }
}
