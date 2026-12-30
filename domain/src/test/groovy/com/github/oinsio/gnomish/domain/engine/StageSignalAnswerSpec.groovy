package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.engine.fake.CheckRouting
import com.github.oinsio.gnomish.domain.engine.fake.FakeWorkspace
import com.github.oinsio.gnomish.domain.engine.fake.InMemoryAttemptPersistence
import com.github.oinsio.gnomish.domain.engine.fake.RecordingEventListener
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedCheckRounds
import com.github.oinsio.gnomish.domain.engine.fake.ScriptedExecutor
import com.github.oinsio.gnomish.domain.engine.fake.StartStates
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.RoundIdentity
import com.github.oinsio.gnomish.domain.engine.port.VerifyChainEnd
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.TransitionRule
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import java.time.Instant
import spock.lang.Specification

/**
 * What the engine makes of a stage round's signal (FR5, NFR-S1 of add-signal-transitions; design D5,
 * rows 13 to 16 of its state table): a signal the law lets the stage give goes through the verify
 * chain and reaches the round's outcome beside the verdict, a signal of a failed round changes
 * nothing, and one the law does not let the stage give burns the attempt with a finding to feed back.
 */
class StageSignalAnswerSpec extends Specification {

    static final AttemptKey KEY = new AttemptKey('TASK-1', 'review', 0)
    static final ToolTrace TRACE = new ToolTrace(KEY, [])
    static final TaskContext CONTEXT = new TaskContext('TASK-1', UntrustedText.tracker('title'), UntrustedText.tracker('body'), [])
    static final VerdictAnswer.Result RESULT = new VerdictAnswer.Result(ResultLevel.ERROR, new Finding('no test', 'Foo.java:3', null),
    FindingFingerprint.of(Optional.of('no-test'), Optional.of('Foo.java'), Optional.empty()))
    static final Verdict FAIL = new Verdict.Fail([
        new Finding('report missing', null, null)
    ])

    def executor = new ScriptedExecutor()
    def checks = new ScriptedCheckRounds()
    def persistence = new InMemoryAttemptPersistence()
    def ports = new EnginePorts(CheckRouting.of(executor, checks, checks, checks), new RecordingEventListener(), persistence,
    VirtualTimeEquipment.create(), RoundIdentity.inPlace())

    static StageDefinition review(List<TransitionRule> rules) {
        new StageDefinition('review', 'purpose', [], [], new StageDefinition.Executor(ExecutorType.API, 'model', [:]),
        'instructions.md', [
            VerifyChecks.builtin('files_exist', [:])
        ], new AutonomyLimits(3), AdvancementMode.AUTO, false, null, rules, Optional.empty())
    }

    static TransitionRule rule(String signal, SignalSource source) {
        new TransitionRule(new Signal(signal), 'review', [source] as Set, OptionalInt.empty(), Optional.empty())
    }

    /** The stage itself may give needs-revision; replan is the arbiter's. */
    static final StageDefinition REVIEW = review([
        rule('needs-revision', SignalSource.STAGE),
        rule('replan', SignalSource.ARBITER)
    ])

    static ExecutionResult signalled(String name) {
        new ExecutionResult(new ExecutionResult.Completed(),
                new ExecutionResult.SignalReply(UntrustedText.subprocess(name), [RESULT]), ExecutorUsage.none(), TRACE, [])
    }

    static ExecutionResult completed() {
        ExecutionResult.completed(ExecutorUsage.none(), TRACE, [])
    }

    private RoundOutcome.Judged round() {
        def poll = new PendingPoll(executor, persistence, ports.time(), ports.listener())
        def chain = new VerifyOrchestrator(new CheckRounds(ports, poll), DescribedExecutors.none(), ports.time().clock(),
                ports.listener(), VerifyChainEnd.unscoped())
        new RoundExecution(ports, chain, poll)
                .execute(CONTEXT, StartStates.at('review'), new FakeWorkspace(), REVIEW, Instant.EPOCH) as RoundOutcome.Judged
    }

    private TaskOutcome run(StageDefinition stage = REVIEW) {
        new Engine().run(new PipelineDefinition('1', new AutonomyLimits(3), [stage]), CONTEXT, StartStates.at('review'),
        new FakeWorkspace(), ports)
    }

    // Scenario: executor/wire-contract / A signal answer of a transform round is read
    def "FR5: a signal the stage may give is the round's signal once its verify chain ran"() {
        given:
        executor.scripted << signalled('needs-revision')
        checks.scripted << new Verdict.Pass(null, [])

        when:
        def outcome = round()

        then: 'the chain judged the round, and the signal is the law\'s own beside the verdict'
        checks.calls.size() == 1
        outcome.verdict() instanceof Verdict.Pass
        outcome.record().result() == AttemptRecord.Result.PASSED
        outcome.record().signal() == Optional.of(new Signal('needs-revision'))
        outcome.signal() == Optional.of(new RoundSignal(new Signal('needs-revision'), [RESULT]))
    }

    def "FR5: a completed round with no signal has none on its outcome"() {
        given:
        executor.scripted << completed()
        checks.scripted << new Verdict.Pass(null, [])

        expect:
        round().signal() == Optional.empty()
    }

    // FR5, row 16: the round fails as any other, and the next round starts at the same stage
    // Scenario: pipeline/stage-transitions / A failed round's signal is ignored
    def "FR5: the signal of a round that fails verification changes nothing"() {
        given:
        executor.scripted << signalled('needs-revision') << completed()
        checks.scripted << FAIL << new Verdict.Pass(null, [])

        when:
        def outcome = run()

        then:
        outcome instanceof TaskOutcome.Completed
        def failed = persistence.entries[0].state
        failed.attemptsUsed() == 1
        failed.position() == new Position.AtStage('review')
        failed.visit().number() == 1
        failed.transitions() == TransitionCounts.none()
        failed.pendingSignal().isEmpty()
        failed.attempts()*.signal() == [Optional.empty()]
    }

    // FR5, row 13: the pass that gave a signal takes the rule's target, never the stage's exit
    def "FR5: a passing round's signal is never recorded as an ordinary pass"() {
        given:
        executor.scripted << signalled('needs-revision') << completed()
        checks.scripted << new Verdict.Pass(null, []) << new Verdict.Pass(null, [])

        when:
        run()

        then: 'the one stage of the pipeline would exit to the end; the rule leads back to it'
        def recorded = persistence.entries[0].state
        recorded.position() == new Position.AtStage('review')
        recorded.visit().opening() == VisitOpening.SIGNALLED
        recorded.attempts()*.signal() == [
            Optional.of(new Signal('needs-revision'))
        ]
        recorded.transitions().task() == 1
    }

    // FR4: a check that reaches no verdict stops the round before its signal counts
    def "FR5: the signal of a round that cannot be verified changes nothing"() {
        given:
        executor.scripted << signalled('needs-revision')
        checks.scripted << new Verdict.CannotVerify(UntrustedText.subprocess('no tool'), UntrustedText.subprocess(''))

        when:
        def outcome = run()

        then:
        outcome instanceof TaskOutcome.Escalated
        outcome.finalState().position() == new Position.AtStage('review')
        outcome.finalState().visit().number() == 1
        outcome.finalState().transitions() == TransitionCounts.none()
        outcome.finalState().attempts()*.signal() == [Optional.empty()]
    }

    // Scenario: pipeline/stage-transitions / A signal the law does not list for the stage is a malformed answer
    def "FR5, NFR-S1: a signal the stage may not give (#name) burns the attempt, runs no check and is told to the next one"() {
        given:
        executor.scripted << signalled(name) << completed()
        checks.scripted << new Verdict.Pass(null, [])

        when:
        def outcome = run(review(rules))

        then: 'the first round is a quality failure at the same stage; no transition is counted'
        outcome instanceof TaskOutcome.Completed
        def refused = persistence.entries[0].state
        refused.attemptsUsed() == 1
        refused.attempts()[0].result() == AttemptRecord.Result.QUALITY_FAILURE
        refused.position() == new Position.AtStage('review')
        refused.transitions() == TransitionCounts.none()

        and: 'only the second round was verified, and it read why the first was refused'
        checks.calls.size() == 1
        def verdict = executor.requests[1].feedback()*.verdict()
        verdict == [
            new Verdict.Fail([new Finding(told, null, null)])
        ]

        where:
        name | rules || told
        'replan' | REVIEW.transitionRules() || "the answer gives the signal 'replan', which this stage may not give; it may give only 'needs-revision'"
        'Needs-Revision' | REVIEW.transitionRules() + rule('split', SignalSource.STAGE) || "the answer gives the signal 'Needs-Revision', which this stage may not give; it may give only 'needs-revision', 'split'"
        'needs-revision' | [] || "the answer gives the signal 'needs-revision', which this stage may not give; it may give no signal"
    }
}
