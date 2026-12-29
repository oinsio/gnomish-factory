package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.adapter.agent.DecisionPromptBuilder;
import com.github.oinsio.gnomish.adapter.agent.program.ConsultResultMapping;
import com.github.oinsio.gnomish.adapter.law.UnreadableLawFileException;
import com.github.oinsio.gnomish.domain.engine.ConsultOutcome;
import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.DescribedExecutors;
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage;
import com.github.oinsio.gnomish.domain.engine.Stop;
import com.github.oinsio.gnomish.domain.engine.TaskRun;
import com.github.oinsio.gnomish.domain.engine.port.DecisionRound;
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor;
import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection;
import com.github.oinsio.gnomish.domain.pipeline.ExecutorSettings;
import com.github.oinsio.gnomish.domain.pipeline.PipelineDefinition;
import com.github.oinsio.gnomish.executorcontract.Bounds;
import com.github.oinsio.gnomish.executorcontract.ExecutorContractJson;
import com.github.oinsio.gnomish.executorcontract.ExecutorName;
import com.github.oinsio.gnomish.executorcontract.ExecutorRequest;
import com.github.oinsio.gnomish.executorcontract.ExecutorResult;
import com.github.oinsio.gnomish.executorcontract.Policy;
import com.github.oinsio.gnomish.executorcontract.Role;
import com.github.oinsio.gnomish.executorcontract.RoleInputs;
import com.github.oinsio.gnomish.executorcontract.Workspace;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.util.List;

/**
 * The application-side wrapper of one arbiter consult (design D2 of add-decision-arbiter), the {@link
 * DecisionRound} the engine's port sees, in the shape of a check round ({@link CheckRound}): it
 * resolves the executor the stage's {@code decisions.executor} block names in the run's {@link
 * ExecutorRegistry}, binds that entry's check half to the round's working copy ({@link
 * RegistryEntry#consulted}) — so the request runs through the one agent round runner, or a program's
 * one executor, whose working-copy check refuses a {@code decision} run that wrote — and sends it one
 * {@code decision} request: read-only, the block's settings, the request's option texts, and the
 * question {@link DecisionPromptBuilder} composes from the frozen rules and the request as delimited
 * data. The contract result is mapped by the one consult mapping ({@link ConsultResultMapping}). No
 * arbiter adapter exists beside the runner.
 *
 * <p>The executor is named once, through {@link DescribedExecutors#executorOf(DecisionsSection)} — the
 * owner of "who ran this" (D7): the name the registry resolves is the name the mapping's reasons
 * carry. Rules the frozen law could not read are the consult's infrastructure failure ({@link
 * ConsultOutcome.CannotConsult}), found before any environment is bound; every other failure an
 * executor reports arrives as its result and is classified by the mapping. The environment is the
 * one a judge check gets (D3): in a run with boxes, a judge box of the consult's own at the round's
 * snapshot commit, which the round's working copy names; on the host, the host environment over the
 * working copy. It is bound per try and released when the try ends, whatever it answered or threw:
 * the request is handed to the run's {@link InfrastructureRetry}, which issues it again in a new
 * environment only after an {@code environment} failure (D14), and the earlier tries' usage reaches
 * the consult mapping beside the last result. Each try ends through the consult's {@link BoundTry},
 * the one owner of a try's end (design D20 of fix-egress-denial-channel), which reads the try's egress
 * denials from the environment before releasing it, best-effort, so the consult's answer stands
 * whatever the read does; the denials of every try are collected there, oldest try first, and ride
 * the consult's outcome to the asking round's record (D20). A consult that fails before any
 * environment is bound carries none.
 *
 * <p>A decided consult is applied as the event "arbiter decided" through the {@link DecisionLog} the
 * run's assembly attached, and then announced by its advisory note (D7, D9, D12; design D17, D23 of
 * model-task-run-aggregate): on a task branch the task's one decision append, in the in-place run
 * the task run it keeps in memory. The run continues from the task run the log returns. An assembly
 * that attached none hands {@link DecisionLog#unattached()}, which refuses, so the engine ends the
 * run as aborted instead of continuing on a decision no medium records.
 *
 * <p>Implements FR5, FR7, FR12, NFR-S2, NFR-R2 of add-decision-arbiter; FR20, FR21, NFR-R1 of
 * fix-egress-denial-channel; FR14 of model-task-run-aggregate.
 */
final class ConsultRound implements DecisionRound {

    /** The working copy as a consult names it: the executor reads the one it was bound to. */
    private static final String WORKSPACE = ".";

    /** The longest excerpt of a failure's message the factory's reason quotes. */
    private static final int EXCERPT_CHARS = 512;

    private final ExecutorRegistry registry;
    private final DecisionPromptBuilder prompts;
    private final DescribedExecutors described;
    private final DecisionLog decisions;
    private final InfrastructureRetry retry;

    /**
     * @param registry the run's executors by name, the same the check dispatch resolves in; never null
     * @param prompts the consult's prompt builder over the run's frozen law; never null
     * @param described what the describe preflight obtained for the run, the consult executor's namer;
     *     never null
     * @param decisions the run's decision log a decided consult is applied and announced through;
     *     {@link DecisionLog#unattached()} when the assembly attached none; never null
     * @param retry the run's one owner of issuing a request again (D14); never null
     */
    ConsultRound(
            ExecutorRegistry registry,
            DecisionPromptBuilder prompts,
            DescribedExecutors described,
            DecisionLog decisions,
            InfrastructureRetry retry) {
        this.registry = registry;
        this.prompts = prompts;
        this.described = described;
        this.decisions = decisions;
        this.retry = retry;
    }

    @Override
    public TaskRun record(String taskId, Decision decision, PipelineDefinition definition) {
        return decisions.record(taskId, decision, definition);
    }

    @Override
    public ConsultOutcome consult(StageExecutor.Request round, Stop.DecisionNeeded request) {
        DecisionsSection decisions = round.stage().decisions();
        if (decisions == null) {
            return cannotConsult("stage '" + round.stage().name() + "' declares no decisions section");
        }
        String executor = described.executorOf(decisions).name();
        String question;
        try {
            question = prompts.decisionInput(
                    decisions, round.context(), round.stage().name(), request);
        } catch (UnreadableLawFileException e) {
            return cannotConsult("the decision rules of stage '" + round.stage().name() + "' cannot be read: "
                    + UntrustedText.factory(String.valueOf(e.getMessage())).excerpt(EXCERPT_CHARS));
        }
        var consult = new ExecutorRequest(
                Role.DECISION,
                new Workspace(WORKSPACE),
                new Policy.ReadOnly(),
                RoleInputs.decision(
                        question,
                        // The console exit: the normalisation the mapping compares the choice in.
                        request.options().all().stream()
                                .map(option -> option.wording().forConsole())
                                .toList()),
                ExecutorContractJson.settingsTree(ExecutorSettings.ofCheckHalf(decisions.executor())),
                Bounds.none(),
                List.of(),
                null);
        var entry = registry.resolve(new ExecutorName(executor));
        // The end of every try of this consult, and the denials of each, which the outcome carries (D20).
        var tries = new BoundTry(executor, Role.DECISION);
        var retried = retry.issue(new IssuedRequest() {
            @Override
            public String executor() {
                return executor;
            }

            @Override
            public Role role() {
                return Role.DECISION;
            }

            @Override
            public ExecutorResult issue() {
                // An environment lives for this one try: a retry binds a new one (D14).
                return tries.run(
                        entry.consulted(round.workspace()),
                        bound -> bound.executor().start(consult));
            }
        });
        return ConsultResultMapping.toConsult(
                executor, request, retried.result(), retried.earlierUsage(), tries.denials());
    }

    private static ConsultOutcome cannotConsult(String why) {
        // Found before any environment is bound: no try ran, so no denial exists.
        return new ConsultOutcome.CannotConsult(UntrustedText.factory(why), ExecutorUsage.none(), List.of());
    }
}
