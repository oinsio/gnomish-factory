package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.port.PendingTurn
import com.github.oinsio.gnomish.domain.pipeline.Severity
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Duration
import spock.lang.Specification

/**
 * EngineEvent cross-cutting supertype behaviour: {@code taskId()} is reachable
 * for every one of the twelve sealed variants (key-carrying events delegate to
 * {@code key.taskId()}), letting a consumer filter the whole stream by task
 * (UX2), and an exhaustive switch resolves all twelve variants (design D7).
 * Implements FR12 of add-stage-engine.
 */
class EngineEventTaskIdSpec extends Specification {

    private static AttemptKey sampleKey() {
        new AttemptKey('t1', 'build', 0)
    }

    private static CheckRef sampleCheckRef() {
        new CheckRef(0, UntrustedText.manifest('command:./gradlew test'))
    }

    private static CheckResult sampleCheckResult() {
        new CheckResult(sampleCheckRef(), new Verdict.Pass(null, []), Duration.ofMillis(5), Severity.BLOCKING, [])
    }

    private static EngineEvent.PendingPolled samplePolled(AttemptKey key = sampleKey()) {
        new EngineEvent.PendingPolled(key, new PendingSubject.Check(sampleCheckRef()), 'scm-status', UntrustedText.subprocess('k-1'),
                PendingTurn.Origin.ISSUED, Duration.ofSeconds(30), Duration.ofMinutes(9))
    }

    private static EngineEvent.PendingTimedOut sampleTimedOut(AttemptKey key = sampleKey()) {
        new EngineEvent.PendingTimedOut(key, new PendingSubject.Check(sampleCheckRef()), 'scm-status', UntrustedText.subprocess('k-1'),
                Duration.ofMinutes(10), new ExecutionResult.Failed(ExecutionResult.FailureClass.QUALITY,
                UntrustedText.factory('timed out'), [], null))
    }

    private static EngineEvent.ArbiterConsulted sampleConsulted(AttemptKey key = sampleKey()) {
        new EngineEvent.ArbiterConsulted(key, new RecordedConsult('claude', DecisionScope.TASK, java.time.Instant.EPOCH,
                new RecordedConsult.CannotDecide(UntrustedText.agent('no rule')), []), UntrustedText.agent('Keep it?'))
    }

    private static EngineEvent.TransitionTaken sampleTaken() {
        new EngineEvent.TransitionTaken('t1', new EntryReason(new RuleRef('review', new Signal('needs-revision')), SignalSource.STAGE), 'build', 2)
    }

    private static EngineEvent.TransitionRefused sampleRefused() {
        new EngineEvent.TransitionRefused('t1', new PositionChoice.Refused(new RuleRef('review', new Signal('needs-revision')),
                PositionChoice.Limit.RULE, 5), SignalSource.ARBITER)
    }

    private static TaskState sampleState() {
        StartStates.at('build')
    }

    private static ToolTrace sampleTrace() {
        new ToolTrace(sampleKey(), [])
    }

    private static TaskOutcome sampleOutcome() {
        new TaskOutcome.Completed(sampleState(), FinalContextFixture.ANY)
    }

    // FR12: taskId() is reachable via the EngineEvent supertype for all twelve variants (UX2)
    def "taskId() is reachable via the EngineEvent supertype for #description"() {
        expect: 'the shared accessor returns the run-correlating task id'
        (event as EngineEvent).taskId() == 't1'

        where:
        description | event
        'RunStarted' | new EngineEvent.RunStarted('t1', new Position.AtStage('build'), 0, UsageSnapshot.EMPTY)
        'AttemptStarted' | new EngineEvent.AttemptStarted(sampleKey())
        'ExecutionFinished' | new EngineEvent.ExecutionFinished(sampleKey(), Participants.transform('ghost', ExecutorUsage.none()), new RoundExecutor('ghost', null), new ExecutionResult.Completed())
        'CheckStarted' | new EngineEvent.CheckStarted(sampleKey(), sampleCheckRef())
        'PendingPolled' | samplePolled()
        'PendingTimedOut' | sampleTimedOut()
        'CheckFinished' | new EngineEvent.CheckFinished(sampleKey(), sampleCheckResult(), null)
        'AttemptFinished' | new EngineEvent.AttemptFinished(sampleKey(), sampleState(), sampleTrace())
        'ArbiterConsulted' | sampleConsulted()
        'TransitionTaken' | sampleTaken()
        'TransitionRefused' | sampleRefused()
        'TaskFinished' | new EngineEvent.TaskFinished('t1', sampleOutcome())
    }

    // FR12: key-carrying events delegate taskId() to key.taskId()
    def "key-carrying events delegate taskId() to key.taskId() for #description"() {
        given: 'a key naming task t1'
        def key = sampleKey()

        expect: 'taskId() equals the key task id'
        (event as EngineEvent).taskId() == key.taskId()

        where:
        description | event
        'AttemptStarted' | new EngineEvent.AttemptStarted(new AttemptKey('t1', 'build', 0))
        'ExecutionFinished' | new EngineEvent.ExecutionFinished(new AttemptKey('t1', 'build', 0), Participants.transform('ghost', ExecutorUsage.none()), new RoundExecutor('ghost', null), new ExecutionResult.Completed())
        'CheckStarted' | new EngineEvent.CheckStarted(new AttemptKey('t1', 'build', 0), sampleCheckRef())
        'PendingPolled' | samplePolled(new AttemptKey('t1', 'build', 0))
        'PendingTimedOut' | sampleTimedOut(new AttemptKey('t1', 'build', 0))
        'CheckFinished' | new EngineEvent.CheckFinished(new AttemptKey('t1', 'build', 0), sampleCheckResult(), null)
        'AttemptFinished' | new EngineEvent.AttemptFinished(new AttemptKey('t1', 'build', 0), sampleState(), sampleTrace())
        'ArbiterConsulted' | sampleConsulted(new AttemptKey('t1', 'build', 0))
    }

    // FR12: an exhaustive switch over EngineEvent handles all twelve variants
    def "an exhaustive switch over EngineEvent handles all twelve variants for #description"() {
        expect: 'the switch resolves each variant to its label'
        label(event as EngineEvent) == description

        where:
        description | event
        'RunStarted' | new EngineEvent.RunStarted('t1', new Position.AtStage('build'), 0, UsageSnapshot.EMPTY)
        'AttemptStarted' | new EngineEvent.AttemptStarted(sampleKey())
        'ExecutionFinished' | new EngineEvent.ExecutionFinished(sampleKey(), Participants.transform('ghost', ExecutorUsage.none()), new RoundExecutor('ghost', null), new ExecutionResult.Completed())
        'CheckStarted' | new EngineEvent.CheckStarted(sampleKey(), sampleCheckRef())
        'PendingPolled' | samplePolled()
        'PendingTimedOut' | sampleTimedOut()
        'CheckFinished' | new EngineEvent.CheckFinished(sampleKey(), sampleCheckResult(), null)
        'AttemptFinished' | new EngineEvent.AttemptFinished(sampleKey(), sampleState(), sampleTrace())
        'ArbiterConsulted' | sampleConsulted()
        'TransitionTaken' | sampleTaken()
        'TransitionRefused' | sampleRefused()
        'TaskFinished' | new EngineEvent.TaskFinished('t1', sampleOutcome())
    }

    private static String label(EngineEvent event) {
        switch (event) {
            case EngineEvent.RunStarted: return 'RunStarted'
            case EngineEvent.AttemptStarted: return 'AttemptStarted'
            case EngineEvent.ExecutionFinished: return 'ExecutionFinished'
            case EngineEvent.CheckStarted: return 'CheckStarted'
            case EngineEvent.PendingPolled: return 'PendingPolled'
            case EngineEvent.PendingTimedOut: return 'PendingTimedOut'
            case EngineEvent.CheckFinished: return 'CheckFinished'
            case EngineEvent.AttemptFinished: return 'AttemptFinished'
            case EngineEvent.ArbiterConsulted: return 'ArbiterConsulted'
            case EngineEvent.TransitionTaken: return 'TransitionTaken'
            case EngineEvent.TransitionRefused: return 'TransitionRefused'
            case EngineEvent.TaskFinished: return 'TaskFinished'
            default: throw new AssertionError((Object) 'non-exhaustive switch')
        }
    }
}
