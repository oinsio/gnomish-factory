package com.github.oinsio.gnomish.domain.engine

import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.Signal
import com.github.oinsio.gnomish.domain.pipeline.SignalSource
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.pendingkey.PendingKey
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * The one failure-class mapping (FR7, FR2 of define-executor-contract; design D4, D10): every
 * status and failure class of an {@link ExecutionResult} maps to one {@link AttemptAccounting},
 * one row per case. The engine-level effect of each row is pinned by {@link
 * ExecutorOutcomeTableSpec}.
 *
 * <p>Implements FR7, FR2 of define-executor-contract; FR5 of add-signal-transitions.
 */
class ExecutorOutcomeClassifierSpec extends Specification {

    static final def KEY = new AttemptKey('TASK-1', 'build', 0)
    static final def FINDING = new Finding('the migration drops a column', 'V3.sql:12', 'irreversible')
    static final def DENIAL = new Denial(new Finding('egress denied: evil.example.com:443', null, null), null)
    static final def RESULT = new VerdictAnswer.Result(ResultLevel.ERROR, FINDING, Optional.empty())
    static final def REPLY = new ExecutionResult.VerdictReply(new VerdictAnswer.Sarif([], null))
    static final def SIGNAL = new ExecutionResult.SignalReply(UntrustedText.agent('needs-revision'), [RESULT])
    static final def REFUSED_SIGNAL = new ExecutionResult.SignalReply(UntrustedText.agent('plan-invalid'), [RESULT])

    /** The stage may give needs-revision itself; plan-invalid is the arbiter's. */
    static final StageDefinition STAGE = AdvancementSignalSpec.stage('build', AdvancementMode.AUTO, [
        AdvancementSignalSpec.rule(new Signal('needs-revision'), 'build', [
            SignalSource.STAGE,
            SignalSource.HUMAN
        ] as Set),
        AdvancementSignalSpec.rule(new Signal('plan-invalid'), 'build', [SignalSource.ARBITER] as Set)
    ])

    static final def REASON = UntrustedText.agent('reported reason')

    static ExecutionResult result(ExecutionResult.Status status, ExecutionResult.Answer answer = null) {
        new ExecutionResult(status, answer, ExecutorUsage.none(), new ToolTrace(KEY, []), [DENIAL])
    }

    static ExecutionResult.Failed failed(ExecutionResult.FailureClass failureClass) {
        new ExecutionResult.Failed(failureClass, REASON, [FINDING], null)
    }

    // FR7, FR2: each status and class maps to exactly the accounting the table prescribes
    def "#row classifies as its table accounting"() {
        expect:
        ExecutorOutcomeClassifier.classify(input, STAGE) == accounting

        where:
        row | input | accounting
        'completed' | result(new ExecutionResult.Completed()) | new AttemptAccounting.Proceed(Optional.empty())
        'completed + verdict reply' | result(new ExecutionResult.Completed(), REPLY) | new AttemptAccounting.Proceed(Optional.empty())
        'completed + a signal of the stage' | result(new ExecutionResult.Completed(), SIGNAL) |
                new AttemptAccounting.Proceed(Optional.of(new RoundSignal(new Signal('needs-revision'), [RESULT])))
        'completed + a signal the arbiter gives' | result(new ExecutionResult.Completed(), REFUSED_SIGNAL) |
                new AttemptAccounting.BurnAttempt([
                    new Finding("the answer gives the signal 'plan-invalid', which this stage may not give; it may give only 'needs-revision'", null, null)
                ])
        'completed + decision-request' | result(new ExecutionResult.Completed(),
                new ExecutionResult.DecisionRequest(UntrustedText.agent('which db?'), [UntrustedText.agent('pg')])) |
                new AttemptAccounting.EndStage(AttemptRecord.Result.DECISION_NEEDED,
                new Stop.DecisionNeeded(UntrustedText.agent('which db?'), ConsultOptions.ofGnome([UntrustedText.agent('pg')])))
        'failed/quality' | result(failed(ExecutionResult.FailureClass.QUALITY)) | new AttemptAccounting.BurnAttempt([FINDING])
        'failed/infrastructure' | result(failed(ExecutionResult.FailureClass.INFRASTRUCTURE)) |
                new AttemptAccounting.Escalate(new EscalationReport.CannotExecute(REASON, [DENIAL]), true)
        'failed/limit' | result(failed(ExecutionResult.FailureClass.LIMIT)) |
                new AttemptAccounting.EndStage(AttemptRecord.Result.BUDGET_EXHAUSTED, new Stop.BudgetExhausted(REASON))
        'pending (transform)' | result(new ExecutionResult.Pending(new PendingKey('k-1'), null, PendingState.RUNNING, null, null)) |
                new AttemptAccounting.Escalate(new EscalationReport.CannotExecute(ExecutorOutcomeClassifier.UNPOLLABLE, [DENIAL]), false)
    }

    // FR7: the table covers every failure class — a new class without a row fails here
    def "the table names every status, failure class and answer"() {
        expect:
        ExecutionResult.FailureClass.values().toList() == [
            ExecutionResult.FailureClass.QUALITY,
            ExecutionResult.FailureClass.INFRASTRUCTURE,
            ExecutionResult.FailureClass.LIMIT
        ]
        ExecutionResult.Status.permittedSubclasses*.simpleName as Set == [
            'Completed',
            'Failed',
            'Pending'
        ] as Set
        ExecutionResult.Answer.permittedSubclasses*.simpleName as Set == [
            'DecisionRequest',
            'SignalReply',
            'VerdictReply'
        ] as Set
    }

    // FR7: a burn copies the findings it carries
    def "BurnAttempt copies its findings"() {
        given:
        def source = [FINDING]

        when:
        def burn = new AttemptAccounting.BurnAttempt(source)
        source.clear()

        then:
        burn.findings() == [FINDING]
    }

    static final def PENDING = new ExecutionResult.Pending(new PendingKey('k-1'), null, PendingState.RUNNING, null, null)
    static final def QUESTION = new ExecutionResult.DecisionRequest(UntrustedText.agent('which db?'), [UntrustedText.agent('pg')])

    // FR19, FR2 of migrate-verify-to-executor-contract (D21, D22; human decision 2026-11-12): the
    // readers ask the owner instead of reading the status, and each answer is the table read once
    // FR10 of add-subscription-limit-gate (D18): the closer's proof asks the owner whether the round completed
    def "the owner answers its readers for #row: verifiable #verifiable, completed #completed, pending #pending, failure #failure"() {
        expect:
        ExecutorOutcomeClassifier.verifiable(input, STAGE) == verifiable
        ExecutorOutcomeClassifier.completed(input) == completed
        ExecutorOutcomeClassifier.pending(input) == Optional.ofNullable(pending ? input.status() : null)
        ExecutorOutcomeClassifier.failure(input) == Optional.ofNullable(failure ? input.status() : null)

        where:
        row | input || verifiable | completed | pending | failure
        'completed' | result(new ExecutionResult.Completed()) || true | true | false | false
        'completed + verdict reply' | result(new ExecutionResult.Completed(), REPLY) || true | true | false | false
        'completed + decision-request' | result(new ExecutionResult.Completed(), QUESTION) || false | true | false | false
        'completed + a signal of the stage' | result(new ExecutionResult.Completed(), SIGNAL) || true | true | false | false
        'completed + a refused signal' | result(new ExecutionResult.Completed(), REFUSED_SIGNAL) || false | true | false | false
        'failed/quality' | result(failed(ExecutionResult.FailureClass.QUALITY)) || false | false | false | true
        'failed/infrastructure' | result(failed(ExecutionResult.FailureClass.INFRASTRUCTURE)) || false | false | false | true
        'failed/limit' | result(failed(ExecutionResult.FailureClass.LIMIT)) || false | false | false | true
        'pending' | result(PENDING) || false | false | true | false
    }
}
