package com.github.oinsio.gnomish.app

import com.github.oinsio.gnomish.app.port.check.BoundCheck
import com.github.oinsio.gnomish.app.port.check.PendingAdoption
import com.github.oinsio.gnomish.app.port.check.TryDenials
import com.github.oinsio.gnomish.domain.engine.CheckRef
import com.github.oinsio.gnomish.domain.engine.EntryExplanation
import com.github.oinsio.gnomish.domain.engine.TaskContext
import com.github.oinsio.gnomish.domain.engine.fake.BudgetedVirtualSleeper
import com.github.oinsio.gnomish.domain.engine.fake.VirtualClock
import com.github.oinsio.gnomish.domain.engine.fake.VirtualTimeEquipment
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor
import com.github.oinsio.gnomish.domain.pipeline.AdvancementMode
import com.github.oinsio.gnomish.domain.pipeline.AutonomyLimits
import com.github.oinsio.gnomish.domain.pipeline.ExecutorType
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck
import com.github.oinsio.gnomish.domain.pipeline.fixture.VerifyChecks
import com.github.oinsio.gnomish.domain.verification.ProtectedChanges
import com.github.oinsio.gnomish.executorcontract.Executor
import com.github.oinsio.gnomish.executorcontract.ExecutorResult
import com.github.oinsio.gnomish.executorcontract.FailureClass
import com.github.oinsio.gnomish.executorcontract.InfrastructureReason
import com.github.oinsio.gnomish.executorcontract.ModelUsage
import com.github.oinsio.gnomish.executorcontract.Status
import com.github.oinsio.gnomish.executorcontract.Usage
import com.github.oinsio.gnomish.executorcontract.UsageProvenance
import com.github.oinsio.gnomish.untrustedtext.UntrustedText
import spock.lang.Specification

/**
 * The fixture of the check round's retry specs (FR12 of add-decision-arbiter, design D14): a {@link
 * CheckRound} whose binder hands out, per try, an executor answering the next scripted result, over
 * the run's retry owner on virtual time; it counts the bindings and the releases, and records, in
 * order, each try's read of its denials and its release.
 */
abstract class CheckRoundRetrySpecBase extends Specification {

    static final VerifyCheck.Executor CHECK = VerifyChecks.builtin('judge', [:])

    final BudgetedVirtualSleeper sleeper = new BudgetedVirtualSleeper(new VirtualClock())
    final InfrastructureRetry retry = new InfrastructureRetry(VirtualTimeEquipment.waitingOn(sleeper))
    int bound = 0
    int released = 0
    final List<String> steps = []

    static StageExecutor.Request request() {
        new StageExecutor.Request(new TaskContext('TASK-1', UntrustedText.tracker('t'), UntrustedText.tracker('b'), []),
        new StageDefinition('build', 'p', [], [], new StageDefinition.Executor(ExecutorType.AGENT_CLI, 'm', [:]),
        'i.md', [], new AutonomyLimits(3), AdvancementMode.AUTO), new com.github.oinsio.gnomish.domain.engine.port.Workspace() {}, 2, [], new EntryExplanation.NoReason(),
        CHECK, CheckRef.of(0, CHECK))
    }

    static Usage usage(long input, BigDecimal cost = null) {
        new Usage(UsageProvenance.REPORTED, null, ['m': new ModelUsage(input, 0, 0, 0, cost)], [])
    }

    static ExecutorResult environment(Usage usage = usage(1)) {
        new ExecutorResult(Status.FAILED, FailureClass.INFRASTRUCTURE, null, UntrustedText.factory('the guard of box-1 is not running'),
                null, usage, [], null, null, null, InfrastructureReason.ENVIRONMENT, null)
    }

    static ExecutorResult passing(Usage usage = usage(10)) {
        new ExecutorResult(Status.COMPLETED, null, null, null,
                com.github.oinsio.gnomish.executorcontract.ExecutorContractJson.reader().readTree('{"version":"2.1.0","runs":[]}'),
                usage, [])
    }

    /**
     * A round whose binder hands out, per try, an executor answering the next of {@code answers}, and
     * the next of {@code reads} as the try's read of its denials ({@link TryDenials#NONE} once they
     * run out).
     */
    CheckRound round(List<ExecutorResult> answers, PendingAdoption adoption = null, List<TryDenials> reads = []) {
        def remaining = new ArrayList<>(answers)
        def remainingReads = new ArrayList<>(reads)
        def binder = {
            ->
            bound++
            def answer = remaining.remove(0)
            def read = remainingReads ? remainingReads.remove(0) : TryDenials.NONE
            new BoundCheck([
                start: { request -> answer },
                poll: { request, key -> answer },
                describe: { -> null }
            ] as Executor, adoption, {
                ->
                released++
                steps << 'release'
            }, {
                ->
                steps << 'read'
                read.read()
            } as TryDenials)
        } as CheckBinder
        new CheckRound(binder, CHECK, retry, VerdictInput.IDENTIFIER_ONLY, new ProtectedChanges([]))
    }
}
