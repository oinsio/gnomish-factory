package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.domain.engine.ExecutionResult;
import com.github.oinsio.gnomish.domain.engine.port.PendingTurn;
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor;
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck;
import java.util.Objects;

/**
 * The engine's one {@link StageExecutor} port as a run's assembly presents it (design D18 of
 * migrate-verify-to-executor-contract, as amended 2026-11-12): a request that names a check as its
 * subject is a check round, and goes to the run's {@link CheckDispatch} — the check's registry entry
 * bound to the check and the request's working copy, behind the pin decorator, wrapped as a {@link
 * CheckRound} — and every other request is a stage round, and goes to the run's stage chain. The
 * route sits outside the stage chain, so a check round reaches no stage executor, no snapshot and no
 * resume re-verification, and the engine still sees one port (proposal G1). The check's identity in
 * the round, which the request carries with the check, goes to the binding with it (design D14 as
 * amended 2026-11-13), and so does the request's stage (design D2 as amended 2026-12-04, item 3, of
 * harden-verification-integrity).
 *
 * <p>Implements FR1, FR2, FR13 of migrate-verify-to-executor-contract; FR3 of
 * harden-verification-integrity; FR8 of add-subscription-limit-gate.
 */
final class CheckRoundRoute implements StageExecutor {

    private final StageExecutor stages;
    private final CheckDispatch checks;

    /**
     * @param stages the run's stage chain: the dispatch with its decorators; never null
     * @param checks the run's check dispatch; never null
     */
    CheckRoundRoute(StageExecutor stages, CheckDispatch checks) {
        this.stages = Objects.requireNonNull(stages, "stages");
        this.checks = Objects.requireNonNull(checks, "checks");
    }

    @Override
    public ExecutionResult execute(Request request) {
        VerifyCheck.Executor check = request.check();
        return check == null ? stages.execute(request) : bound(request, check).execute(request);
    }

    /**
     * A poll takes the route its {@code start} took: a stage round's to the stage chain, a check
     * round's to a fresh binding of the check (design D11 of extract-agent-round-runner).
     */
    @Override
    public ExecutionResult poll(Request request, PendingTurn turn) {
        VerifyCheck.Executor check = request.check();
        return check == null
                ? stages.poll(request, turn)
                : bound(request, check).poll(request, turn);
    }

    /**
     * A stage request's question goes where its {@code execute} goes, to the stage chain, whose
     * resume re-verification is the one executor answering yes; a check request never reaches that
     * decorator, so its answer is no (design D19 of add-subscription-limit-gate).
     */
    @Override
    public boolean answersFromRecord(Request request) {
        return request.check() == null && stages.answersFromRecord(request);
    }

    private StageExecutor bound(Request request, VerifyCheck.Executor check) {
        return checks.bind(
                check, Objects.requireNonNull(request.checkRef(), "checkRef"), request.workspace(), request.stage());
    }
}
