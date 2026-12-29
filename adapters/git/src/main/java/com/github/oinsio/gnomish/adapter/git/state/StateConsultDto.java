package com.github.oinsio.gnomish.adapter.git.state;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import java.util.List;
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
 * <p>{@code denials} are the egress denials of the consult's tries, in the one denial shape attempts
 * use ({@link StateDenialMapper}); written on every consult, possibly empty, as an attempt's list is,
 * and absent from a document written before it existed, which reads as an empty list (design D20,
 * FR20, NFR-R2 of fix-egress-denial-channel). No derived field reads it. The task record's recorded
 * escalation shares this wire form, so its consults carry the list too.
 *
 * <p>Uses {@link JsonTypeInfo.As#PROPERTY} as {@link StateStopDto} does: a {@code consult.type} this
 * build does not know fails the bind, so the document is unreadable rather than read as a request
 * no arbiter answered.
 *
 * <p>Implements FR5, FR6, FR9, NFR-R1 of add-decision-arbiter; FR20, NFR-R2 of
 * fix-egress-denial-channel.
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
     * @param signal the signal the chosen option gives, for an option the law added; omitted for the
     *     gnome's own, and absent in a document written before the field existed (FR9 of
     *     add-signal-transitions)
     * @param rationale the consult's reasoning, or null when it gave none
     * @param denials the egress denials of the consult's tries; empty when there were none or the
     *     document predates the field
     */
    record Decided(
            String type,
            String author,
            @Nullable String scope,
            String at,
            String chosen,

            @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable
            String signal,

            @Nullable String rationale,
            List<StateDenialDto> denials)
            implements StateConsultDto {

        public Decided {
            denials = StateDenialMapper.absentAsEmpty(denials);
        }
    }

    /**
     * The consult answered with no choice among the request's options.
     *
     * @param type the discriminator, always {@code "cannotDecide"}
     * @param author the consult executor's registry name
     * @param scope the decision scope token, or null in a document written before the field existed
     * @param at the instant the outcome was taken, ISO-8601
     * @param reason why no option was chosen
     * @param denials the egress denials of the consult's tries; empty when there were none or the
     *     document predates the field
     */
    record CannotDecide(
            String type, String author, @Nullable String scope, String at, String reason, List<StateDenialDto> denials)
            implements StateConsultDto {

        public CannotDecide {
            denials = StateDenialMapper.absentAsEmpty(denials);
        }
    }

    /**
     * No answer could be obtained from the consult.
     *
     * @param type the discriminator, always {@code "cannotConsult"}
     * @param author the consult executor's registry name
     * @param scope the decision scope token, or null in a document written before the field existed
     * @param at the instant the outcome was taken, ISO-8601
     * @param reason what failed
     * @param denials the egress denials of the consult's tries; empty when there were none or the
     *     document predates the field
     */
    record CannotConsult(
            String type, String author, @Nullable String scope, String at, String reason, List<StateDenialDto> denials)
            implements StateConsultDto {

        public CannotConsult {
            denials = StateDenialMapper.absentAsEmpty(denials);
        }
    }
}
