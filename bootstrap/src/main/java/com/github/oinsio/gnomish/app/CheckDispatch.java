package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.adapter.check.PinCheck;
import com.github.oinsio.gnomish.app.port.check.BoundCheck;
import com.github.oinsio.gnomish.domain.engine.CheckRef;
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor;
import com.github.oinsio.gnomish.domain.engine.port.Workspace;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck;
import com.github.oinsio.gnomish.executorcontract.ExecutorName;

/**
 * The check dispatch of a run (design D18 of migrate-verify-to-executor-contract, as amended
 * 2026-11-10): a check's executor name resolved in the run's {@link ExecutorRegistry}, the entry
 * bound to the check and its working copy at resolution, the bound executor put behind the run's
 * {@link PinCheck} by the entry's describe (design D17: the pin decorator, for a check whose pin set
 * is not empty), and the {@link CheckRound} wrapper built over it as the {@link StageExecutor} the
 * engine's port sees (design D14), handed the bound executor's {@code PendingAdoption} role as the
 * entry's binding built it — no decorator takes the role, neither the binding's guard probe (design
 * D13 of extract-agent-round-runner) nor the pin-check, so it travels in the {@code BoundCheck} — and
 * the release of the environment the entry bound it in, which the round runs when its request ends
 * (a program's fresh box per request, design D11 as amended 2026-11-14). The binding is handed to the
 * round as a {@link CheckBinder} and runs once per try, so a request the run's {@link
 * InfrastructureRetry} issues again is bound in a new box (design D14 of add-decision-arbiter). It
 * keeps nothing it bound.
 * The engine reaches it through {@link
 * CheckRoundRoute}, for every request that names a check (task 4.2f), so no check runs unpinned. A
 * {@code judge} check arrives in its round view, named by the executor its block resolves to, and
 * is bound like every other (design D2 of extract-agent-round-runner): its criteria preflight runs
 * first, so a judge whose criteria cannot be read binds no executor and materializes no box, and its
 * request carries the criteria prompt as its role input ({@link VerdictInput}). The protected paths
 * the attempt changed are read next, once for the request, and the same way (design D3 of
 * harden-verification-integrity): a list that cannot be read binds nothing and reaches no executor,
 * and a known one goes to the round, whose request carries it.
 *
 * <p>Implements FR1, FR3, FR11, FR13, FR16 of migrate-verify-to-executor-contract; FR4 of
 * extract-agent-round-runner; FR4 of harden-verification-integrity; FR12 of add-decision-arbiter.
 */
final class CheckDispatch {

    private final ExecutorRegistry registry;
    private final PinCheck pins;
    private final VerdictInput input;
    private final InfrastructureRetry retry;

    /**
     * @param registry the run's executors by name, the same the stage dispatch resolves in; never null
     * @param pins the run's pin-check, over the commit its law was frozen from; never null
     * @param input the role input of the run's check requests, over its frozen law; never null
     * @param retry the run's one owner of issuing a request again (design D14 of add-decision-arbiter);
     *     never null
     */
    CheckDispatch(ExecutorRegistry registry, PinCheck pins, VerdictInput input, InfrastructureRetry retry) {
        this.registry = registry;
        this.pins = pins;
        this.input = input;
        this.retry = retry;
    }

    /**
     * The round wrapper of {@code check}, bound to its working copy behind its pin-check.
     *
     * @param check the check to run; never null
     * @param ref the check's identity in the round, which its binding scopes pending runs to; never null
     * @param workspace the check's working copy; never null
     * @param stage the request's stage, whose verify list holds the check (design D2 as amended
     *     2026-12-04, item 3, of harden-verification-integrity); never null
     * @return the wrapper the engine's port sees; never null
     * @throws IllegalStateException when the run registered no executor under the check's name — a
     *     wiring defect, since the law load refuses an unknown name; an entry that binds no check round
     *     throws the same when the round runs and binds it
     */
    StageExecutor bind(VerifyCheck.Executor check, CheckRef ref, Workspace workspace, StageDefinition stage) {
        var refusal = input.refusal(check);
        if (refusal.isPresent()) {
            return new RefusedCheckRound(check, refusal.get());
        }
        return switch (input.protectedChanges(check)) {
            case VerdictInput.ProtectedRead.Refused refused -> new RefusedCheckRound(check, refused.refusal());
            case VerdictInput.ProtectedRead.Known known -> {
                var entry = registry.resolve(new ExecutorName(check.executorName()));
                var describe = entry.describe();
                // Bound per try, in the round: a retry binds a new box (design D14 of add-decision-arbiter).
                CheckBinder binder = () -> {
                    var bound = entry.bound(check, ref, workspace, stage);
                    return new BoundCheck(
                            pins.guarding(bound.executor(), check, describe, workspace),
                            bound.adoption(),
                            bound.release(),
                            bound.denials());
                };
                yield new CheckRound(binder, check, retry, input, known.changes());
            }
        };
    }
}
