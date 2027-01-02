package com.github.oinsio.gnomish.app.condition

import com.github.oinsio.gnomish.domain.engine.AttemptKey
import com.github.oinsio.gnomish.domain.engine.ConsultOption
import com.github.oinsio.gnomish.domain.engine.ConsultOutcome
import com.github.oinsio.gnomish.domain.engine.ExecutionResult
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage
import com.github.oinsio.gnomish.domain.engine.ModelUsage
import com.github.oinsio.gnomish.domain.engine.PendingState
import com.github.oinsio.gnomish.domain.engine.TokenUsage
import com.github.oinsio.gnomish.domain.engine.ToolTrace
import com.github.oinsio.gnomish.domain.engine.port.RoundEnd
import com.github.oinsio.gnomish.pendingkey.PendingKey
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * The proof of {@link ProviderConditionCloser} (FR10 of add-subscription-limit-gate, design D18): a
 * round's end proves the provider answers when it is a completed result — a decision request
 * included — or an answered consult, {@code Decided} or {@code CannotDecide}, and in both cases its
 * usage is reported. Nothing else proves it: a failure, a pending result, a consult that could not be
 * consulted, or any end with no reported usage.
 */
class ProviderConditionCloserProofSpec extends Specification {

    static final ExecutorUsage REPORTED = new ExecutorUsage(null, [], ['claude-fable-5': new ModelUsage(new TokenUsage(1, 1, 0, 0), null)])
    static final ExecutorUsage ABSENT = ExecutorUsage.none()
    static final ToolTrace TRACE = new ToolTrace(new AttemptKey('T', 'build', 0), [])

    private static RoundEnd executed(ExecutionResult.Status status, ExecutorUsage usage) {
        new RoundEnd.Executed(new ExecutionResult(status, null, usage, TRACE, []))
    }

    private static RoundEnd decisionRequest(ExecutorUsage usage) {
        new RoundEnd.Executed(ExecutionResult.decisionNeeded(UntrustedText.agent('which?'), [], usage, TRACE, []))
    }

    private static ExecutionResult.Status failed() {
        new ExecutionResult.Failed(ExecutionResult.FailureClass.QUALITY, UntrustedText.agent('red'), [], null)
    }

    private static ExecutionResult.Status pending() {
        new ExecutionResult.Pending(new PendingKey('k'), null, PendingState.RUNNING, null, null)
    }

    def "D18: #name proves the provider answers: #proves"() {
        expect:
        ProviderConditionCloser.provesAnswer(end) == proves

        where:
        name | end || proves
        'completed, reported' | executed(new ExecutionResult.Completed(), REPORTED) || true
        'decision request, reported' | decisionRequest(REPORTED) || true
        'decided, reported' | new RoundEnd.Consulted(new ConsultOutcome.Decided(new ConsultOption.Gnome(UntrustedText.agent('a')), null, REPORTED, [])) || true
        'cannot decide, reported' | new RoundEnd.Consulted(new ConsultOutcome.CannotDecide(UntrustedText.agent('no'), REPORTED, [])) || true
        'completed, usage absent' | executed(new ExecutionResult.Completed(), ABSENT) || false
        'decision request, usage absent' | decisionRequest(ABSENT) || false
        'failed, reported' | executed(failed(), REPORTED) || false
        'pending, reported' | executed(pending(), REPORTED) || false
        'decided, usage absent' | new RoundEnd.Consulted(new ConsultOutcome.Decided(new ConsultOption.Gnome(UntrustedText.agent('a')), null, ABSENT, [])) || false
        'cannot decide, usage absent' | new RoundEnd.Consulted(new ConsultOutcome.CannotDecide(UntrustedText.agent('no'), ABSENT, [])) || false
        'cannot consult, reported' | new RoundEnd.Consulted(new ConsultOutcome.CannotConsult(UntrustedText.agent('down'), REPORTED, [])) || false
    }
}
