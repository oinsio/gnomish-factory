package com.github.oinsio.gnomish.adapter.git.state;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import org.jspecify.annotations.Nullable;

/**
 * The {@code state.json} contract's recorded arbiter consult on a {@code decisionNeeded} stop (design
 * D12 of add-decision-arbiter, as amended 2026-12-07): {@code decided(author, scope, at, chosen,
 * rationale)}, {@code cannotDecide(author, scope, at, reason)} or {@code cannotConsult(author, scope,
 * at, reason)}, mirroring the domain's {@link com.github.oinsio.gnomish.domain.engine.RecordedConsult}
 * and its outcome kinds. {@code author} is the consult executor's registry name, {@code scope} the
 * {@link com.github.oinsio.gnomish.domain.engine.DecisionScope} token (design D8 as amended
 * 2026-12-07; additive: an absent or unknown token reads as {@code task}) and {@code at} an ISO-8601
 * instant. No usage
 * is written here: the attempt's {@code decision} usage entry is the consult's one usage carrier.
 *
 * <p>Uses {@link JsonTypeInfo.As#PROPERTY} as {@link StateStopDto} does: a {@code consult.type} this
 * build does not know fails the bind, so the document is unreadable rather than read as a request
 * no arbiter answered.
 *
 * <p>Implements FR5, FR6, FR9, NFR-R1 of add-decision-arbiter.
 */
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, include = JsonTypeInfo.As.PROPERTY, property = "type")
@JsonSubTypes({
    @JsonSubTypes.Type(value = StateConsultDto.Decided.class, name = "decided"),
    @JsonSubTypes.Type(value = StateConsultDto.CannotDecide.class, name = "cannotDecide"),
    @JsonSubTypes.Type(value = StateConsultDto.CannotConsult.class, name = "cannotConsult")
})
public sealed interface StateConsultDto {

    /**
     * The consult chose one of the request's options.
     *
     * @param type the discriminator, always {@code "decided"}
     * @param author the consult executor's registry name
     * @param scope the decision scope token, or null in a document written before the field existed
     * @param at the instant the outcome was taken, ISO-8601
     * @param chosen the request's option the consult chose
     * @param rationale the consult's reasoning, or null when it gave none
     */
    record Decided(
            String type,
            String author,
            @Nullable String scope,
            String at,
            String chosen,
            @Nullable String rationale) implements StateConsultDto {}

    /**
     * The consult answered with no choice among the request's options.
     *
     * @param type the discriminator, always {@code "cannotDecide"}
     * @param author the consult executor's registry name
     * @param scope the decision scope token, or null in a document written before the field existed
     * @param at the instant the outcome was taken, ISO-8601
     * @param reason why no option was chosen
     */
    record CannotDecide(
            String type, String author, @Nullable String scope, String at, String reason) implements StateConsultDto {}

    /**
     * No answer could be obtained from the consult.
     *
     * @param type the discriminator, always {@code "cannotConsult"}
     * @param author the consult executor's registry name
     * @param scope the decision scope token, or null in a document written before the field existed
     * @param at the instant the outcome was taken, ISO-8601
     * @param reason what failed
     */
    record CannotConsult(
            String type, String author, @Nullable String scope, String at, String reason) implements StateConsultDto {}
}
