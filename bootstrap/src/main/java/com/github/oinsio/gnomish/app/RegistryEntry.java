package com.github.oinsio.gnomish.app;

import com.github.oinsio.gnomish.adapter.agent.program.ProgramCheckBinding;
import com.github.oinsio.gnomish.adapter.agent.program.RoundExecutorFactory;
import com.github.oinsio.gnomish.adapter.agent.runner.AgentCheckBinding;
import com.github.oinsio.gnomish.adapter.agent.runner.AgentRunners;
import com.github.oinsio.gnomish.adapter.agent.runner.AgentStageRounds;
import com.github.oinsio.gnomish.adapter.law.PipelineLaw;
import com.github.oinsio.gnomish.app.port.check.BoundCheck;
import com.github.oinsio.gnomish.app.port.check.TryDenials;
import com.github.oinsio.gnomish.domain.engine.CheckRef;
import com.github.oinsio.gnomish.domain.engine.port.Workspace;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import com.github.oinsio.gnomish.domain.pipeline.VerifyCheck;
import com.github.oinsio.gnomish.executorcontract.Describe;
import com.github.oinsio.gnomish.executorcontract.Executor;
import com.github.oinsio.gnomish.executorcontract.ExecutorName;
import org.jspecify.annotations.Nullable;

/**
 * One name of the {@link ExecutorRegistry} (design D18 of migrate-verify-to-executor-contract, as
 * amended 2026-11-10): the executor's name, its describe answer and its long-lived collaborators,
 * built at run assembly, with the executor bound at resolution — never a ready {@link Executor}. A
 * stage entry binds through its {@link RoundExecutorFactory}, by the open round's execution
 * environment (a law's program, the {@code command} built-in); a check entry binds through its
 * {@link CheckBinding}, by the check and its working copy (the five verdict built-ins). A law's
 * program binds a check through its {@link ProgramCheckBinding}, in a fresh box per request, and only
 * in a run that has fresh boxes (task 5.3; proposal NG14): run assembly refuses a law whose program
 * check would run elsewhere ({@code ProgramCheckPlacement}), so no law reaches {@link #executor}'s
 * refusal. The agent entry ({@link #agent}, design D12 of extract-agent-round-runner) binds its stage
 * rounds through an {@link AgentStageRounds} and each check request through its {@link
 * AgentCheckBinding}: a fresh box per request in a run that has boxes, the host environment in a run
 * that has none. An arbiter consult binds through the same check half ({@link #consulted}, design D3
 * of add-decision-arbiter). The entry keeps nothing it bound.
 *
 * <p>Implements FR1, FR3, FR13 of migrate-verify-to-executor-contract; FR9, FR10 of
 * define-executor-contract; FR14 of extract-agent-round-runner; FR7 of add-decision-arbiter; FR14 of
 * fix-egress-denial-channel.
 */
final class RegistryEntry {

    private final ExecutorName name;
    private final DescribeSource describe;
    private final @Nullable RoundExecutorFactory rounds;
    private final @Nullable BuiltInCheck check;
    private final @Nullable BoxedBinding boxed;
    private final @Nullable ConsultBinding consult;

    private RegistryEntry(
            ExecutorName name,
            DescribeSource describe,
            @Nullable RoundExecutorFactory rounds,
            @Nullable BuiltInCheck check,
            @Nullable BoxedBinding boxed,
            @Nullable ConsultBinding consult) {
        this.name = name;
        this.describe = describe;
        this.rounds = rounds;
        this.check = check;
        this.boxed = boxed;
        this.consult = consult;
    }

    /** The entry of an executor that runs stage rounds, named by {@code rounds}; never null. */
    static RegistryEntry stage(Describe describe, RoundExecutorFactory rounds) {
        return new RegistryEntry(new ExecutorName(rounds.name()), () -> describe, rounds, null, null, null);
    }

    /**
     * The entry of a law's {@code program}: its stage rounds, and its check rounds through a fresh box
     * per request in a run that has fresh boxes.
     *
     * @param describe the executor's describe answer; never null
     * @param rounds what binds its executor to each open round's environment; never null
     * @param checks its check binding over the run's fresh boxes, or {@code null} for a run with none
     * @return the entry, named by {@code rounds}; never null
     */
    static RegistryEntry program(Describe describe, RoundExecutorFactory rounds, @Nullable ProgramCheckBinding checks) {
        return checks == null
                ? new RegistryEntry(new ExecutorName(rounds.name()), () -> describe, rounds, null, null, null)
                : new RegistryEntry(
                        new ExecutorName(rounds.name()), () -> describe, rounds, null, checks::bind, checks::consulted);
    }

    /**
     * The agent entry (design D12 of extract-agent-round-runner): its stage rounds over the runner bound
     * to each round's environment, and its check rounds over the runner bound to each request's own
     * environment; its describe is the dialect's, asked at each read rather than at run assembly, so
     * building the entry for every run reads nothing the dialect's describe reads (the base URL).
     *
     * @param runners the entry's runner construction; never null
     * @param law the run's frozen law, the source of each stage round's prompt; never null
     * @param checks its check binding, in a fresh box or on the host; never null
     * @return the entry, named by {@code runners}; never null
     */
    static RegistryEntry agent(AgentRunners<?> runners, PipelineLaw law, AgentCheckBinding checks) {
        return new RegistryEntry(
                new ExecutorName(runners.name()),
                runners::describe,
                new AgentStageRounds(runners, law),
                null,
                (ref, workspace) -> checks.bind(workspace),
                checks::bind);
    }

    /**
     * The entry of an executor that runs check rounds, bound to each check and working copy by {@code
     * check}, in no environment of its own: each try reads {@code denials}, the box the run's check
     * source holds across the chain (design D14 of fix-egress-denial-channel).
     *
     * @param name the executor's name; never null
     * @param describe the executor's describe answer; never null
     * @param check what binds the executor to one check round; never null
     * @param denials the read of the run's held box, which every check try of the entry asks; never null
     * @return the entry; never null
     */
    static RegistryEntry check(ExecutorName name, Describe describe, CheckBinding check, TryDenials denials) {
        return new RegistryEntry(name, () -> describe, null, new BuiltInCheck(check, denials), null, null);
    }

    /** The executor's name; never null. */
    ExecutorName name() {
        return name;
    }

    /** The executor's describe answer, the same for every binding; never null. */
    Describe describe() {
        return describe.describe();
    }

    /**
     * The stage binding: what the shared round wrapper asks for each round's request and for the
     * executor bound to the round's environment.
     *
     * @return the round-executor factory; never null
     * @throws IllegalStateException when the executor runs no stage round
     */
    RoundExecutorFactory rounds() {
        if (rounds == null) {
            throw new IllegalStateException("executor '" + name.value() + "' runs check rounds only, not a stage's");
        }
        return rounds;
    }

    /**
     * The executor of one check request and what releases its environment when the request ends: a
     * program's, in a fresh box of its own; a built-in's, in no environment of its own.
     *
     * @param judged the check the executor judges; never null
     * @param ref the judged check's identity in the round; never null
     * @param workspace the check's working copy; never null
     * @param stage the stage whose verify list holds the check, which a program's and the agent's
     *     binding ignore; never null
     * @return the bound check; never null
     * @throws IllegalStateException when the executor runs no check round in this run
     */
    BoundCheck bound(VerifyCheck.Executor judged, CheckRef ref, Workspace workspace, StageDefinition stage) {
        if (boxed != null) {
            return boxed.bind(ref, workspace);
        }
        // A built-in runs in the environment the run's check source holds (a held verification box, or
        // the host), so its try reads that source's held box (design D14 of fix-egress-denial-channel).
        return new BoundCheck(
                executor(judged, ref, workspace, stage),
                null,
                () -> {},
                builtIn().denials());
    }

    /**
     * One arbiter consult's executor through the check half, in the environment a judge check gets
     * (FR7, design D3 of add-decision-arbiter): a judge box at the round's commit, or the host's.
     *
     * @param workspace the working copy of the round that stopped on the request; never null
     * @return the bound consult and its release; never null
     * @throws IllegalStateException when the executor binds no consult in this run (a verdict built-in;
     *     a program in a run without fresh boxes)
     */
    BoundCheck consulted(Workspace workspace) {
        if (consult == null) {
            throw new IllegalStateException("executor '" + name.value() + "' binds no decision round in this run");
        }
        return consult.bind(workspace);
    }

    /**
     * The check binding of a built-in: a new executor for one check round, in no environment of its own.
     *
     * @param judged the check the executor judges; never null
     * @param ref the judged check's identity in the round; never null
     * @param workspace the check's working copy; never null
     * @param stage the stage whose verify list holds the check; never null
     * @return the bound executor; never null
     * @throws IllegalStateException when the executor runs no check round in this run
     */
    Executor executor(VerifyCheck.Executor judged, CheckRef ref, Workspace workspace, StageDefinition stage) {
        return builtIn().binding().bind(judged, ref, workspace, stage);
    }

    private BuiltInCheck builtIn() {
        if (check == null) {
            throw new IllegalStateException("executor '" + name.value() + "' runs no check round in this run");
        }
        return check;
    }

    /** A built-in's check half: its binding, and the read of the box the run's check source holds. */
    private record BuiltInCheck(CheckBinding binding, TryDenials denials) {}

    /** Where an entry's describe answer comes from: the answer it was built with, or its dialect's. */
    @FunctionalInterface
    private interface DescribeSource {

        Describe describe();
    }

    /** How an entry binds one check request in an environment of its own. */
    @FunctionalInterface
    private interface BoxedBinding {
        BoundCheck bind(CheckRef ref, Workspace workspace);
    }

    /** How an entry binds one arbiter consult in an environment of its own. */
    @FunctionalInterface
    private interface ConsultBinding {
        BoundCheck bind(Workspace workspace);
    }
}
