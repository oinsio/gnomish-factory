package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.adapter.agent.program.PendingTurnRun;
import com.github.oinsio.gnomish.adapter.agent.program.ProgramResultMapping;
import com.github.oinsio.gnomish.app.port.check.BoundCheck;
import com.github.oinsio.gnomish.app.port.check.PendingAdoption;
import com.github.oinsio.gnomish.app.port.check.TryDenials;
import com.github.oinsio.gnomish.domain.engine.AttemptKey;
import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.ExecutionResult;
import com.github.oinsio.gnomish.domain.engine.port.PendingTurn;
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor;
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck;
import com.github.oinsio.gnomish.domain.verification.ProtectedChanges;
import com.github.oinsio.gnomish.executorcontract.Bounds;
import com.github.oinsio.gnomish.executorcontract.Executor;
import com.github.oinsio.gnomish.executorcontract.ExecutorContractJson;
import com.github.oinsio.gnomish.executorcontract.ExecutorRequest;
import com.github.oinsio.gnomish.executorcontract.ExecutorResult;
import com.github.oinsio.gnomish.executorcontract.Policy;
import com.github.oinsio.gnomish.executorcontract.Role;
import com.github.oinsio.gnomish.executorcontract.RoleInputs;
import com.github.oinsio.gnomish.executorcontract.Workspace;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The application-side wrapper of one check round (design D14, D18 of
 * migrate-verify-to-executor-contract): the {@link StageExecutor} the engine's port sees, built at
 * resolution over the executor bound to the check and its working copy. Each {@link #execute} sends
 * the check a {@code verdict} request — read-only, the check's settings, the working copy as the
 * built-in names it — and maps the contract result through the one mapping of a contract result onto
 * the engine's shape ({@link ProgramResultMapping}), in role {@code verdict}, so a verdict answer
 * crosses the port as an {@code ExecutionResult.VerdictReply}.
 *
 * <p>The port's operation selects the arm (D14) through {@link PendingTurnRun}, the one choice a
 * stage round makes too: {@link #execute} → {@code start}; {@link #poll} → {@code poll} by the turn's
 * key, a recorded key ({@link PendingTurn.Origin#RECORDED}, resume only) first handed to the bound
 * executor's {@link PendingAdoption} when it takes that role — the only way a recorded key reaches an
 * executor's own pending runs — in the one environment the request was bound in. Every check round
 * of a run reaches this wrapper through {@link CheckRoundRoute} and {@link CheckDispatch} (task 4.2f).
 *
 * <p>The round binds its executor when it runs, once per try (design D14 of add-decision-arbiter): a
 * {@code start} is handed to the run's {@link InfrastructureRetry} as an {@link IssuedRequest}, so a
 * try whose box failed is issued again in a new box, and the earlier tries' usage reaches the mapping
 * beside the last result; a request with a pending turn is bound once and never issued again (NG7).
 *
 * <p>This is the one place a {@code verdict} request's role inputs are built (design D3, D8 of
 * harden-verification-integrity): the text {@link VerdictInput} renders and the protected paths the
 * attempt changed, which the dispatch read for this request from the run's one source through the
 * matcher {@code diff-scope} uses, carried as {@code roleInputs.protectedChanges} and, for a judge,
 * rendered into its prompt's data block from the same list.
 *
 * <p>A check try's egress denials are read where the try ends (design D14, D20 of
 * fix-egress-denial-channel): each try runs through the request's {@link BoundTry}, the one owner of a
 * try's end, which reads the binding's {@link TryDenials} after the request and before the release;
 * the denials of every try of a request, earlier tries first, reach the engine's result beside the
 * executor's own. The read is best-effort (NFR-R1): a read that throws is no denial, and the try's
 * answer stands.
 *
 * <p>Implements FR1, FR2, FR3, FR11, FR13, NFR-R1 of migrate-verify-to-executor-contract; FR4 of
 * extract-agent-round-runner; FR4, NFR-O1 of harden-verification-integrity; FR12 of add-decision-arbiter; FR14, FR21, NFR-R1 of fix-egress-denial-channel.
 */
final class CheckRound implements StageExecutor {

    /** The working copy as a check round names it: the built-in reads the one it was bound to. */
    private static final String WORKSPACE = ".";

    private final String executor;
    private final CheckBinder binder;
    private final VerifyCheck.Executor check;
    private final InfrastructureRetry retry;
    private final VerdictInput input;
    private final ProtectedChanges protectedChanges;

    /**
     * A round over an executor bound in no environment of its own, of a run with no law: it binds that
     * one executor, releases nothing, issues its request once, names the check by its identifier, and
     * names no protected change, since a run with no law declares no protected path.
     *
     * @param bound the executor bound to {@code check} and its working copy, behind its pin-check;
     *     never null
     * @param adoption the same executor's adoption role, as its binding built it before any decorator;
     *     {@code null} for an executor that does not take the role
     * @param check the check the round judges; never null
     */
    CheckRound(Executor bound, @Nullable PendingAdoption adoption, VerifyCheck.Executor check) {
        this(
                // Bound in no environment of its own: there is no guard whose denials to read.
                () -> new BoundCheck(bound, adoption, () -> {}, TryDenials.NONE),
                check,
                InfrastructureRetry.once(),
                VerdictInput.IDENTIFIER_ONLY,
                new ProtectedChanges(List.of()));
    }

    /**
     * @param binder what binds the check's executor in a new environment, behind its pin-check, once
     *     per try; the environment is released when that try ends, whatever it answered or threw;
     *     never null
     * @param check the check the round judges; never null
     * @param retry the run's one owner of issuing a request again (design D14 of add-decision-arbiter);
     *     never null
     * @param input the run's role input of a check's request; never null
     * @param protectedChanges the protected paths the attempt changed, read for this request; never
     *     null
     */
    CheckRound(
            CheckBinder binder,
            VerifyCheck.Executor check,
            InfrastructureRetry retry,
            VerdictInput input,
            ProtectedChanges protectedChanges) {
        this.executor = check.executorName();
        this.binder = binder;
        this.check = check;
        this.retry = retry;
        this.input = input;
        this.protectedChanges = protectedChanges;
    }

    /**
     * The round of a check refused ahead of its request — a judge whose criteria cannot be read: it
     * binds nothing, asks no executor, and answers {@code refusal} through the one mapping every
     * check round's answer takes.
     *
     * @param check the check; never null
     * @param refusal the check's answer; never null
     * @return the round; never null
     */
    static StageExecutor refused(VerifyCheck.Executor check, ExecutorResult refusal) {
        return new StageExecutor() {
            @Override
            public ExecutionResult execute(Request request) {
                return engineResult(check.executorName(), request, new RetriedResult(refusal, List.of()), List.of());
            }

            @Override
            public ExecutionResult poll(Request request, PendingTurn turn) {
                return engineResult(check.executorName(), request, new RetriedResult(refusal, List.of()), List.of());
            }
        };
    }

    @Override
    public ExecutionResult execute(Request request) {
        return run(request, null);
    }

    /**
     * A check's poll is a check round of its own, as its {@code start} is: the request binds a fresh
     * environment and releases it when it ends (design D14 of migrate-verify-to-executor-contract;
     * D11 of extract-agent-round-runner, as amended 2026-11-25).
     */
    @Override
    public ExecutionResult poll(Request request, PendingTurn turn) {
        return run(request, turn);
    }

    private ExecutionResult run(Request request, @Nullable PendingTurn turn) {
        var verdict = new ExecutorRequest(
                Role.VERDICT,
                new Workspace(WORKSPACE),
                new Policy.ReadOnly(),
                RoleInputs.verdict(
                        input.text(check, request.context(), request.stage().name(), protectedChanges),
                        ProtectedChangesWire.of(protectedChanges)),
                ExecutorContractJson.settingsTree(check.settings()),
                Bounds.none(),
                List.of(),
                null);
        // The end of every try of this request, and the environment's denials of each, oldest try first.
        var tries = new BoundTry(executor, Role.VERDICT);
        if (turn != null) {
            // A pending turn is continued only by its pending record: bound once, never issued again (NG7).
            var polled = new RetriedResult(once(verdict, turn, tries), List.of());
            return engineResult(executor, request, polled, tries.denials());
        }
        var retried = retry.issue(new IssuedRequest() {
            @Override
            public String executor() {
                return executor;
            }

            @Override
            public Role role() {
                return Role.VERDICT;
            }

            @Override
            public ExecutorResult issue() {
                return once(verdict, null, tries);
            }
        });
        return engineResult(executor, request, retried, tries.denials());
    }

    /**
     * One try: binds a new environment and sends the request as the turn selects, through the
     * request's {@code tries}, which read the try's denials and release the environment — a box lives
     * for this one try: its start, or its adoption and poll.
     */
    private ExecutorResult once(ExecutorRequest verdict, @Nullable PendingTurn turn, BoundTry tries) {
        BoundCheck bound = binder.bind();
        return tries.run(bound, b -> PendingTurnRun.run(b.executor(), b.adoption(), verdict, turn));
    }

    private static ExecutionResult engineResult(
            String executor, Request request, RetriedResult retried, List<Denial> denials) {
        var key = new AttemptKey(request.context().taskId(), request.stage().name(), request.attempt());
        return ProgramResultMapping.toEngine(
                executor, Role.VERDICT, key, retried.result(), denials, retried.earlierUsage());
    }
}
