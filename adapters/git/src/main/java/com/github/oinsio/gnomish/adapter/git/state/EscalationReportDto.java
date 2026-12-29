package com.github.oinsio.gnomish.adapter.git.state;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.github.oinsio.gnomish.domain.engine.EscalationKind;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The {@code task.json} contract's escalation-report shape, used both nested
 * inside {@link TaskOutcomeDto.Escalated#report()} and standalone as the
 * top-level {@code lastEscalation} field (FR5): one of the seven {@link
 * com.github.oinsio.gnomish.domain.engine.EscalationReport} kinds, mirrored
 * 1:1 — {@link AttemptsExhausted}, {@link DecisionNeeded}, {@link CannotVerify},
 * {@link PipelineMismatch}, {@link CannotExecute}, {@link BudgetExhausted},
 * {@link TransitionStopped}.
 *
 * <p>Uses {@link JsonTypeInfo.As#PROPERTY} rather than {@code EXISTING_PROPERTY}
 * — see {@link TaskOutcomeDto}'s type-level note for why this contract cannot
 * reuse {@code status.json}'s {@code EXISTING_PROPERTY} idiom.
 *
 * <p>Implements FR3, FR4 of add-git-workflow; FR7 of define-executor-contract; FR7 of
 * add-signal-transitions.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "type")
@JsonSubTypes({
    @JsonSubTypes.Type(value = EscalationReportDto.AttemptsExhausted.class, name = EscalationKind.ATTEMPTS_EXHAUSTED),
    @JsonSubTypes.Type(value = EscalationReportDto.DecisionNeeded.class, name = EscalationKind.DECISION_NEEDED),
    @JsonSubTypes.Type(value = EscalationReportDto.CannotVerify.class, name = EscalationKind.CANNOT_VERIFY),
    @JsonSubTypes.Type(value = EscalationReportDto.PipelineMismatch.class, name = EscalationKind.PIPELINE_MISMATCH),
    @JsonSubTypes.Type(value = EscalationReportDto.CannotExecute.class, name = EscalationKind.CANNOT_EXECUTE),
    @JsonSubTypes.Type(value = EscalationReportDto.BudgetExhausted.class, name = EscalationKind.BUDGET_EXHAUSTED),
    @JsonSubTypes.Type(value = EscalationReportDto.TransitionStopped.class, name = EscalationKind.TRANSITION_STOPPED)
})
public sealed interface EscalationReportDto {

    /**
     * The resolved attempt limit was hit.
     *
     * @param type the discriminator, always {@link EscalationKind#ATTEMPTS_EXHAUSTED}
     * @param limit the resolved attempt limit that was reached
     */
    record AttemptsExhausted(String type, int limit) implements EscalationReportDto {}

    /**
     * A human decision was requested.
     *
     * <p>{@code consults} and {@code capReached} carry what the stage's arbiter made of the request
     * (design D17 of add-decision-arbiter, as amended at task 7.1a), so the recorded escalation is the
     * report whole and a reader of the last escalation names the same case the park did. Both are
     * additive under contract v1 and omitted when they hold nothing, so a request no arbiter was asked
     * about keeps the bytes it had before they existed; a document written before them binds {@code
     * consults} to null, which the canonical constructor normalizes to empty, and {@code capReached}
     * to null. A consult is written as {@code state.json} writes it on a round's stop ({@link
     * StateConsultDto}): the consult has one wire form.
     *
     * @param type the discriminator, always {@link EscalationKind#DECISION_NEEDED}
     * @param question what the human must decide
     * @param options the candidate answers, free text
     * @param lawOptions the options the law added, with the signal each gives (add-signal-transitions,
     *     design D16); null and omitted when it added none, and in documents written before the field
     * @param consults the arbiter consults that preceded the escalation, oldest first; possibly empty,
     *     absent in documents written before the field existed
     * @param capReached the spent decision cap, or null when the cap was not what parked the request
     */
    record DecisionNeeded(
            String type,
            String question,
            List<String> options,

            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable
            List<StateLawOptionDto> lawOptions,

            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<StateConsultDto> consults,

            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable
            CapReached capReached)
            implements EscalationReportDto {

        public DecisionNeeded {
            consults = absentAsEmpty(consults);
        }
    }

    /**
     * The spent decision cap of a decision request (NFR-C1 of add-decision-arbiter): the stage's
     * {@code maxDecisions} and the arbiter decisions the stage had recorded when the cap was found
     * spent, named by their numbers — positions in the same document's {@code decisions[]}, counted
     * from one — never copied (design D17 as amended at task 7.1b; {@link SpentCapMapper}). Not a kind:
     * the {@code capReached} member of {@link DecisionNeeded}.
     *
     * @param maxDecisions the stage's cap that was reached
     * @param decided the numbers of the arbiter's decisions in the stage, oldest first; possibly empty
     */
    record CapReached(int maxDecisions, List<Integer> decided) {

        public CapReached {
            decided = absentAsEmpty(decided);
        }
    }

    /**
     * An infrastructure failure prevented verifying a check.
     *
     * @param type the discriminator, always {@link EscalationKind#CANNOT_VERIFY}
     * @param check the label of the verify-list check that could not be verified
     * @param reason why the verdict could not be obtained
     * @param details a preserved stack trace or extra detail
     */
    record CannotVerify(String type, String check, String reason, String details) implements EscalationReportDto {}

    /**
     * The recorded task no longer matches the run: exactly one of the three causes is present, the
     * others absent from the document (each omitted when null, so a stale-stage report written before
     * the executor cause existed keeps its bytes).
     *
     * @param type the discriminator, always {@link EscalationKind#PIPELINE_MISMATCH}
     * @param staleStage the recorded stage name absent from the pipeline, or null
     * @param executorVersion the executor whose describe version changed since the pin, or null (FR13
     *     of define-executor-contract)
     * @param goneRule the rule of a recorded signal the pipeline no longer holds, or null (FR15 of
     *     add-signal-transitions)
     */
    record PipelineMismatch(
            String type,

            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable
            String staleStage,

            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable
            ExecutorVersion executorVersion,

            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable
            Rule goneRule)
            implements EscalationReportDto {}

    /**
     * An executor whose describe version differs from the version the task pinned (FR13 of
     * define-executor-contract). Not a kind: the {@code executorVersion} cause of {@link
     * PipelineMismatch}.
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
     * close, so it left no attempt record to hang them on: this escalation is their
     * only place in {@code task.json}. The field is additive under contract v1 — a
     * document written before it existed binds the component to null, which the
     * canonical constructor normalizes to empty, so every pre-existing {@code
     * task.json} stays readable. The denials influence no derived field and never
     * appear in the attempt history.
     *
     * @param type the discriminator, always {@link EscalationKind#CANNOT_EXECUTE}
     * @param cause the failure detail, stack trace preserved
     * @param denials the egress denials of the round that could not execute; possibly
     *     empty, and absent in documents written before the field existed
     */
    record CannotExecute(String type, String cause, List<StateDenialDto> denials) implements EscalationReportDto {

        public CannotExecute {
            denials = StateDenialMapper.absentAsEmpty(denials);
        }
    }

    /**
     * A round ended {@code failed/limit}: a bound of the stage was reached (FR7 of
     * define-executor-contract).
     *
     * @param type the discriminator, always {@link EscalationKind#BUDGET_EXHAUSTED}
     * @param bound the text naming the bound that was reached
     */
    record BudgetExhausted(String type, String bound) implements EscalationReportDto {}

    /**
     * A signalled transition was not taken (FR7 of add-signal-transitions): the rule, the reason's
     * word ({@code ruleLimit}, {@code taskLimit}, {@code noProgress}, the words of {@code
     * TransitionStopped.Reason#wire()}), the limit and the transitions since the last human act, each
     * as the visit it opened, written as {@code state.json} writes a visit ({@link StateVisitDto},
     * through {@link StateVisitMapper}): the visit has one wire form on the branch. For {@code
     * noProgress} the findings that repeat (FR14) are written as {@code state.json} writes a signal's,
     * through {@link StateSignalFindingMapper}.
     *
     * <p>{@code rule}, {@code reason} and {@code transitions} are {@code null} only when a document
     * lacks them, which {@link TaskEscalationMapper} refuses.
     *
     * @param type the discriminator, always {@link EscalationKind#TRANSITION_STOPPED}
     * @param rule the rule whose transition was not taken
     * @param reason the word of why it was not taken
     * @param limit the resolved value of the limit that stopped it
     * @param transitions the visits the transitions since the last human act opened, oldest first;
     *     possibly empty
     * @param findings the findings that repeat; {@code null} (omitted) when there are none
     */
    record TransitionStopped(
            String type,
            @Nullable Rule rule,
            @Nullable String reason,
            int limit,
            @Nullable List<StateVisitDto> transitions,

            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable
            List<@Nullable StateSignalFindingDto> findings)
            implements EscalationReportDto {}

    /**
     * A transition rule, named by the stage that declares it and the signal it answers. Not a kind:
     * the {@code rule} of {@link TransitionStopped} and the {@code goneRule} of {@link
     * PipelineMismatch}. Each field is {@code null} only when a document lacks it, which {@link TaskEscalationMapper} refuses.
     *
     * @param stage the name of the stage that declares the rule
     * @param signal the name of the signal the rule answers
     */
    record Rule(@Nullable String stage, @Nullable String signal) {}

    /**
     * An absent list member — a document written before the member existed — reads as empty. Kept
     * as an explicit static method rather than inline in the compact constructors: PIT's record
     * filter suppresses mutations inside a record's canonical constructor, which would exempt this
     * default from the mutation gate (as {@link StateDenialMapper#absentAsEmpty} for the denials).
     */
    private static <T> List<T> absentAsEmpty(@Nullable List<T> members) {
        return members == null ? List.of() : List.copyOf(members);
    }
}
