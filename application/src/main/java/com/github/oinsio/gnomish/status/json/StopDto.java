package com.github.oinsio.gnomish.status.json;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.github.oinsio.gnomish.DoNotMutate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The JSON contract's per-attempt {@code stop}: {@code none}, {@code decisionNeeded(question,
 * options)}, {@code cannotVerify(check, reason, details)} or {@code budgetExhausted(bound)}, mirroring the domain's {@code Stop}
 * sealed type with a lowerCamel {@code type} discriminator (spec.md). Always present on an
 * attempt — {@code none} for a round that raised no stop — and a pre-release amendment of contract
 * v1: the version stays 1.
 *
 * <p>Implements FR10, FR12 of make-checkpoint-gate-durable; FR7 of define-executor-contract; FR22,
 * UX7 of fix-egress-denial-channel.
 */
@JsonTypeInfo(
        use = JsonTypeInfo.Id.NAME,
        include = JsonTypeInfo.As.EXISTING_PROPERTY,
        property = "type",
        visible = true)
@JsonSubTypes({
    @JsonSubTypes.Type(value = StopDto.None.class, name = "none"),
    @JsonSubTypes.Type(value = StopDto.DecisionNeeded.class, name = "decisionNeeded"),
    @JsonSubTypes.Type(value = StopDto.CannotVerify.class, name = "cannotVerify"),
    @JsonSubTypes.Type(value = StopDto.BudgetExhausted.class, name = "budgetExhausted")
})
public sealed interface StopDto {

    /**
     * The round raised no stop.
     *
     * @param type the discriminator, always {@code "none"}
     */
    record None(String type) implements StopDto {}

    /**
     * The executor asked a human before any check ran. {@code consultDenials} carries the egress
     * denials of the arbiter's consult that answered the request, in the finding shape the round's
     * {@code denials} use and without their identities, apart from the round's list. It is written
     * only when the consult was refused something, so a consult refused nothing — or a request no
     * consult answered — shows no section for them; a reader takes an absent field as empty (FR22,
     * UX7 of fix-egress-denial-channel; design D20), and the record makes it one.
     *
     * @param type the discriminator, always {@code "decisionNeeded"}
     * @param question the question the round recorded
     * @param options the answer options the round recorded, possibly empty
     * @param lawOptions the options the pipeline's law added, each with its signal; omitted when it
     *     added none (FR9 of add-signal-transitions)
     * @param consultDenials the egress denials of the request's consult; omitted when empty
     */
    record DecisionNeeded(
            String type,
            String question,
            List<String> options,

            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable
            List<LawOptionDto> lawOptions,

            @JsonInclude(JsonInclude.Include.NON_EMPTY) List<FindingDto> consultDenials)
            implements StopDto {

        public DecisionNeeded {
            consultDenials = absentAsEmpty(consultDenials);
        }

        /**
         * A document written without the field (no consult, or one refused nothing) reads as empty.
         *
         * <p>{@code @DoNotMutate} ({@code .claude/rules/testing.md}, JVMTI redefinition limit): PIT's
         * mutants of a method inside a record end the minion with RUN_ERROR before any test runs
         * (hcoles/pitest#1285). {@code StatusConsultDenialsSpec} covers both cases.
         */
        @DoNotMutate
        private static List<FindingDto> absentAsEmpty(@Nullable List<FindingDto> denials) {
            return denials == null ? List.of() : List.copyOf(denials);
        }
    }

    /**
     * The verify chain could not reach a verdict.
     *
     * @param type the discriminator, always {@code "cannotVerify"}
     * @param check the label of the check whose verdict could not be obtained
     * @param reason why the verdict could not be obtained
     * @param details the check's supporting detail
     */
    record CannotVerify(String type, String check, String reason, String details) implements StopDto {}

    /**
     * The round ended {@code failed/limit}: a bound of the stage was reached (FR7 of
     * define-executor-contract).
     *
     * @param type the discriminator, always {@code "budgetExhausted"}
     * @param bound the text naming the bound the round reached
     */
    record BudgetExhausted(String type, String bound) implements StopDto {}
}
