package com.github.oinsio.gnomish.domain.engine;

import java.util.List;
import java.util.Map;

/**
 * Builds the {@link ParticipantUsage} entries the engine records for a round (design D14 of
 * define-executor-contract): the stage's executor as a {@code transform} entry, each judge vote as
 * a {@code verdict} entry with its vote index. The engine's per-invocation carriers — {@link
 * ExecutorUsage} for the executor, a per-model {@link ModelUsage} map for a vote — say whether the
 * usage was reported: the executor's carrier holds its provenance (a contract executor's own word,
 * the agent CLI's derived from its map), and a vote's map is {@code ABSENT} exactly when empty
 * ({@link UsageProvenance#of}). Each model's tokens and cost pass into the
 * entry as the carrier holds them: a cost the executor did not report stays absent (FR22).
 *
 * <p>Implements FR15, FR22 of define-executor-contract; NFR-O1 of add-decision-arbiter.
 */
public final class Participants {

    private Participants() {}

    /**
     * The {@code transform} entry of the executor that ran a round.
     *
     * @param executor the registry entry that ran the round, as {@link DescribedExecutors#executorOf}
     *     names it; never blank
     * @param usage what the executor reported for the round; never null
     * @return the entry, with the provenance the carrier holds
     */
    public static ParticipantUsage transform(String executor, ExecutorUsage usage) {
        return new ParticipantUsage(
                ExecutorRole.TRANSFORM,
                executor,
                null,
                usage.provenance(),
                usage.wallTime(),
                usage.tools(),
                usage.byModel());
    }

    /**
     * The {@code decision} entry of an arbiter consult (design D10 of add-decision-arbiter): the round
     * that asked carries it beside its {@code transform} entry, so the one fold of the round's usage
     * counts it under its role.
     *
     * @param executor the registry entry that answered the consult, as {@link
     *     DescribedExecutors#executorOf(com.github.oinsio.gnomish.domain.pipeline.DecisionsSection)}
     *     names it; never blank
     * @param usage what the consult reported; never null
     * @return the entry, with the provenance the carrier holds
     */
    public static ParticipantUsage decision(String executor, ExecutorUsage usage) {
        return new ParticipantUsage(
                ExecutorRole.DECISION,
                executor,
                null,
                usage.provenance(),
                usage.wallTime(),
                usage.tools(),
                usage.byModel());
    }

    /**
     * The {@code verdict} entry of one judge vote.
     *
     * @param executor the executor that cast the vote; never blank
     * @param vote the vote's 0-based index among the round's judge votes; never negative
     * @param byModel the vote's per-model usage; empty when unreported
     * @return the entry, {@code ABSENT} when no usage was reported
     */
    public static ParticipantUsage verdict(String executor, int vote, Map<String, ModelUsage> byModel) {
        return new ParticipantUsage(
                ExecutorRole.VERDICT, executor, vote, UsageProvenance.of(byModel), null, List.of(), byModel);
    }
}
