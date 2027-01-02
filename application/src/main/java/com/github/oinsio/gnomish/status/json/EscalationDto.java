package com.github.oinsio.gnomish.status.json;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.github.oinsio.gnomish.domain.engine.EscalationKind;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The JSON contract's {@code lastEscalation} section: one of the seven {@code
 * EscalationReport} kinds (spec.md). Every variant carries {@code stage}/{@code at}
 * per the canonical example's {@code decisionNeeded} envelope; the domain's {@code
 * EscalationReport} itself carries neither field, and no plumbing reachable from
 * {@code StatusReport} attaches a stage/instant to an
 * escalation, so both render as JSON {@code null} for every variant — a known
 * gap in the mapper (see {@link StatusReportJsonMapper}), not fabricated data.
 *
 * <p>Implements FR11, M3 of add-manual-run; FR7 of define-executor-contract; FR7 of
 * add-signal-transitions.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.EXISTING_PROPERTY, property = "type")
@JsonSubTypes({
    @JsonSubTypes.Type(value = EscalationDto.AttemptsExhausted.class, name = EscalationKind.ATTEMPTS_EXHAUSTED),
    @JsonSubTypes.Type(value = EscalationDto.DecisionNeeded.class, name = EscalationKind.DECISION_NEEDED),
    @JsonSubTypes.Type(value = EscalationDto.CannotVerify.class, name = EscalationKind.CANNOT_VERIFY),
    @JsonSubTypes.Type(value = EscalationDto.PipelineMismatch.class, name = EscalationKind.PIPELINE_MISMATCH),
    @JsonSubTypes.Type(value = EscalationDto.CannotExecute.class, name = EscalationKind.CANNOT_EXECUTE),
    @JsonSubTypes.Type(value = EscalationDto.BudgetExhausted.class, name = EscalationKind.BUDGET_EXHAUSTED),
    @JsonSubTypes.Type(value = EscalationDto.TransitionStopped.class, name = EscalationKind.TRANSITION_STOPPED)
})
public sealed interface EscalationDto {

    /**
     * The resolved attempt limit was hit.
     *
     * @param type the discriminator, always {@link EscalationKind#ATTEMPTS_EXHAUSTED}
     * @param stage the stage the escalation pertains to; {@code null} — not
     *     available from the reachable domain data (see type-level note)
     * @param at ISO-8601 UTC instant of the escalation; {@code null} — not
     *     available from the reachable domain data (see type-level note)
     * @param limit the resolved attempt limit that was reached
     */
    record AttemptsExhausted(
            String type, @Nullable String stage, @Nullable String at, int limit) implements EscalationDto {}

    /**
     * A human decision was requested.
     *
     * @param type the discriminator, always {@link EscalationKind#DECISION_NEEDED}
     * @param stage the stage the escalation pertains to; {@code null} — not
     *     available from the reachable domain data (see type-level note)
     * @param at ISO-8601 UTC instant of the escalation; {@code null} — not
     *     available from the reachable domain data (see type-level note)
     * @param question what the human must decide
     * @param options the candidate answers, free text
     * @param lawOptions the options the pipeline's law added, each with its signal; omitted when it
     *     added none (FR9 of add-signal-transitions)
     */
    record DecisionNeeded(
            String type,
            @Nullable String stage,
            @Nullable String at,
            String question,
            List<String> options,

            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable
            List<LawOptionDto> lawOptions)
            implements EscalationDto {}

    /**
     * An infrastructure failure prevented verifying a check.
     *
     * @param type the discriminator, always {@link EscalationKind#CANNOT_VERIFY}
     * @param stage the stage the escalation pertains to; {@code null} — not
     *     available from the reachable domain data (see type-level note)
     * @param at ISO-8601 UTC instant of the escalation; {@code null} — not
     *     available from the reachable domain data (see type-level note)
     * @param check the label of the verify-list check that could not be verified
     * @param reason why the verdict could not be obtained
     * @param details a preserved stack trace or extra detail
     */
    record CannotVerify(
            String type, @Nullable String stage, @Nullable String at, String check, String reason, String details)
            implements EscalationDto {}

    /**
     * The recorded task no longer matches the run: exactly one cause is present, the others omitted
     * (so a stale-stage line written before the executor cause existed keeps its bytes).
     *
     * @param type the discriminator, always {@link EscalationKind#PIPELINE_MISMATCH}
     * @param stage the stage the escalation pertains to; {@code null} — not
     *     available from the reachable domain data (see type-level note)
     * @param at ISO-8601 UTC instant of the escalation; {@code null} — not
     *     available from the reachable domain data (see type-level note)
     * @param staleStage the recorded stage name absent from the pipeline, or null
     * @param executorVersion the executor whose describe version changed since the task pinned it, or
     *     null (FR13 of define-executor-contract)
     * @param goneRule the rule of a recorded signal the pipeline no longer holds, or null (FR15 of
     *     add-signal-transitions)
     */
    record PipelineMismatch(
            String type,
            @Nullable String stage,
            @Nullable String at,

            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable
            String staleStage,

            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable
            ExecutorVersion executorVersion,

            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable
            Rule goneRule)
            implements EscalationDto {}

    /**
     * The {@code executorVersion} cause of {@link PipelineMismatch} (FR13 of define-executor-contract).
     *
     * @param executor the executor's law name
     * @param recorded the version the task's pin carries
     * @param current the version the run's describe preflight obtained
     */
    record ExecutorVersion(String executor, String recorded, String current) {}

    /**
     * An executor infrastructure failure prevented running the stage.
     *
     * <p>{@code denials} carries the egress denials of the round that could not
     * execute (FR2 of fix-denial-attribution-durability). That round died before its
     * close and left no attempt record, so this escalation is the only place in the
     * document those denials can appear — a gnome that hung while attempting a blocked
     * egress would otherwise report nothing but the hang. Additive under contract v1:
     * an empty array when the round recorded none, and read as empty in documents
     * written before the field existed. It influences no other field.
     *
     * @param type the discriminator, always {@link EscalationKind#CANNOT_EXECUTE}
     * @param stage the stage the escalation pertains to; {@code null} — not
     *     available from the reachable domain data (see type-level note)
     * @param at ISO-8601 UTC instant of the escalation; {@code null} — not
     *     available from the reachable domain data (see type-level note)
     * @param cause the failure detail, stack trace preserved
     * @param denials the egress denials of the round that could not execute;
     *     possibly empty, never null
     */
    record CannotExecute(
            String type, @Nullable String stage, @Nullable String at, String cause, List<FindingDto> denials)
            implements EscalationDto {}

    /**
     * A round ended {@code failed/limit}: a bound of the stage was reached (FR7 of
     * define-executor-contract). The round itself is in the attempt history with its usage.
     *
     * @param type the discriminator, always {@link EscalationKind#BUDGET_EXHAUSTED}
     * @param stage the stage the escalation pertains to; {@code null} — not
     *     available from the reachable domain data (see type-level note)
     * @param at ISO-8601 UTC instant of the escalation; {@code null} — not
     *     available from the reachable domain data (see type-level note)
     * @param bound the text naming the bound that was reached
     */
    record BudgetExhausted(
            String type, @Nullable String stage, @Nullable String at, String bound) implements EscalationDto {}

    /**
     * A signalled transition was not taken: a limit was spent or the rule's findings made no progress
     * (FR7 of add-signal-transitions). It carries what an operator needs to decide what follows: the
     * rule, the reason, the limit, the transitions taken since the last human act, oldest first, and,
     * for no progress, the findings that repeat (FR14; additive under contract v1).
     * The stage the task stands at is the document's {@code position}.
     *
     * @param type the discriminator, always {@link EscalationKind#TRANSITION_STOPPED}
     * @param stage the stage the escalation pertains to; {@code null} — not
     *     available from the reachable domain data (see type-level note)
     * @param at ISO-8601 UTC instant of the escalation; {@code null} — not
     *     available from the reachable domain data (see type-level note)
     * @param rule the rule whose transition was not taken
     * @param reason the reason's word: {@code ruleLimit}, {@code taskLimit} or {@code noProgress}
     * @param limit the resolved value of the limit that stopped it
     * @param transitions the transitions since the last human act, oldest first; possibly empty
     * @param findings the findings that repeat, in the contract's one finding shape; omitted when
     *     empty, which it is for a spent limit
     */
    record TransitionStopped(
            String type,
            @Nullable String stage,
            @Nullable String at,
            Rule rule,
            String reason,
            int limit,
            List<Transition> transitions,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<FindingDto> findings)
            implements EscalationDto {}

    /**
     * A transition rule, named by the stage that declares it and the signal it answers. Not a kind:
     * the {@code rule} of {@link TransitionStopped} and of {@link VisitDto}, and the {@code goneRule}
     * of {@link PipelineMismatch}.
     *
     * @param stage the name of the stage that declares the rule
     * @param signal the name of the signal the rule answers
     */
    record Rule(String stage, String signal) {}

    /**
     * One transition taken: the visit it opened, the rule it followed and who gave the signal. Not a
     * kind: an element of {@link TransitionStopped#transitions()}.
     *
     * @param visit the number of the visit the transition opened
     * @param stage the name of the stage that declares the rule followed
     * @param signal the name of the signal the rule answers
     * @param source who gave the signal: {@code stage}, {@code arbiter} or {@code human}
     */
    record Transition(int visit, String stage, String signal, String source) {}
}
