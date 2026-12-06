package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.adapter.agent.DecisionPromptBuilder;
import com.github.oinsio.gnomish.adapter.agent.program.ConsultResultMapping;
import com.github.oinsio.gnomish.adapter.law.UnreadableLawFileException;
import com.github.oinsio.gnomish.domain.engine.ConsultOutcome;
import com.github.oinsio.gnomish.domain.engine.DescribedExecutors;
import com.github.oinsio.gnomish.domain.engine.ExecutorUsage;
import com.github.oinsio.gnomish.domain.engine.Stop;
import com.github.oinsio.gnomish.domain.engine.port.DecisionRound;
import com.github.oinsio.gnomish.domain.engine.port.StageExecutor;
import com.github.oinsio.gnomish.domain.pipeline.DecisionsSection;
import com.github.oinsio.gnomish.domain.pipeline.ExecutorSettings;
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
 * executor reports arrives as its result and is classified by the mapping. The environment is
 * released when the request ends, whatever it answered or threw.
 *
 * <p>Implements FR7, NFR-S2, NFR-R2 of add-decision-arbiter.
 */
final class ConsultRound implements DecisionRound {

    /** The working copy as a consult names it: the executor reads the one it was bound to. */
    private static final String WORKSPACE = ".";

    /** The longest excerpt of a failure's message the factory's reason quotes. */
    private static final int EXCERPT_CHARS = 512;

    private final ExecutorRegistry registry;
    private final DecisionPromptBuilder prompts;
    private final DescribedExecutors described;

    /**
     * @param registry the run's executors by name, the same the check dispatch resolves in; never null
     * @param prompts the consult's prompt builder over the run's frozen law; never null
     * @param described what the describe preflight obtained for the run, the consult executor's namer;
     *     never null
     */
    ConsultRound(ExecutorRegistry registry, DecisionPromptBuilder prompts, DescribedExecutors described) {
        this.registry = registry;
        this.prompts = prompts;
        this.described = described;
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
            question = prompts.decisionInput(decisions, round.context(), request);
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
                        request.options().stream()
                                .map(UntrustedText::forConsole)
                                .toList()),
                ExecutorContractJson.settingsTree(ExecutorSettings.ofCheckHalf(decisions.executor())),
                Bounds.none(),
                List.of(),
                null);
        var bound = registry.resolve(new ExecutorName(executor)).consulted(round.workspace());
        ExecutorResult result;
        try {
            result = bound.executor().start(consult);
        } finally {
            // An environment lives for this one request.
            bound.release().run();
        }
        return ConsultResultMapping.toConsult(executor, request, result);
    }

    private static ConsultOutcome cannotConsult(String why) {
        return new ConsultOutcome.CannotConsult(UntrustedText.factory(why), ExecutorUsage.none());
    }
}
