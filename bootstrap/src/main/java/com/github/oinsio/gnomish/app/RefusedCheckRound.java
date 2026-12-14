package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.domain.engine.ExecutionResult;
import com.github.oinsio.gnomish.domain.engine.port.PendingTurn;
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor;
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck;
import com.github.oinsio.gnomish.executorcontract.ExecutorResult;
import java.util.List;

/**
 * The round of a check refused ahead of its request — a judge whose criteria cannot be read, a
 * protected-change read that failed (design D3, D8 of harden-verification-integrity): it binds
 * nothing, asks no executor, and answers its refusal through the one mapping every check round's
 * answer takes ({@link CheckRound#engineResult}). No environment was bound, so it carries no egress
 * denial (FR14 of fix-egress-denial-channel). Built only by {@link CheckDispatch}.
 *
 * <p>Implements FR1, FR13 of migrate-verify-to-executor-contract; FR4 of harden-verification-integrity;
 * FR14 of fix-egress-denial-channel.
 */
final class RefusedCheckRound implements StageExecutor {

    private final VerifyCheck.Executor check;
    private final ExecutorResult refusal;

    /**
     * @param check the check; never null
     * @param refusal the check's answer; never null
     */
    RefusedCheckRound(VerifyCheck.Executor check, ExecutorResult refusal) {
        this.check = check;
        this.refusal = refusal;
    }

    @Override
    public ExecutionResult execute(Request request) {
        return answer(request);
    }

    @Override
    public ExecutionResult poll(Request request, PendingTurn turn) {
        return answer(request);
    }

    private ExecutionResult answer(Request request) {
        return CheckRound.engineResult(check.executorName(), request, new RetriedResult(refusal, List.of()), List.of());
    }
}
