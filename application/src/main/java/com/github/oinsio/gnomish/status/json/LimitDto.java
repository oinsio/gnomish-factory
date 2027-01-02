package com.github.oinsio.gnomish.status.json;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/**
 * The JSON contract's {@code limit} of a transition count (design D21 of add-signal-transitions): a
 * known number, unknown because the law was not read, or gone with the rule the law no longer holds.
 *
 * <p>Implements FR16, UX4 of add-signal-transitions.
 */
@JsonTypeInfo(
        use = JsonTypeInfo.Id.NAME,
        include = JsonTypeInfo.As.EXISTING_PROPERTY,
        property = "type",
        visible = true)
@JsonSubTypes({
    @JsonSubTypes.Type(value = LimitDto.Known.class, name = "known"),
    @JsonSubTypes.Type(value = LimitDto.Unknown.class, name = "unknown"),
    @JsonSubTypes.Type(value = LimitDto.RuleGone.class, name = "ruleGone")
})
public sealed interface LimitDto {

    /**
     * The law holds the limit.
     *
     * @param type the discriminator, always {@code "known"}
     * @param value the limit
     */
    record Known(String type, int value) implements LimitDto {}

    /**
     * The law was not read.
     *
     * @param type the discriminator, always {@code "unknown"}
     */
    record Unknown(String type) implements LimitDto {}

    /**
     * The law no longer holds the counted rule.
     *
     * @param type the discriminator, always {@code "ruleGone"}
     */
    record RuleGone(String type) implements LimitDto {}
}
