package com.github.oinsio.gnomish.status.json;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/**
 * The JSON contract's top-level {@code law}: which law the limits of {@code transitions} and
 * the approval's stage of {@code pendingSignal} were read from, mirroring {@code StatusLawReading}
 * with a lowerCamel {@code type} discriminator (design D21 of add-signal-transitions). Additive
 * under contract v1, omitted when the document carries neither section.
 *
 * <p>Implements FR16, UX4 of add-signal-transitions.
 */
@JsonTypeInfo(
        use = JsonTypeInfo.Id.NAME,
        include = JsonTypeInfo.As.EXISTING_PROPERTY,
        property = "type",
        visible = true)
@JsonSubTypes({
    @JsonSubTypes.Type(value = LawDto.OfRun.class, name = "ofRun"),
    @JsonSubTypes.Type(value = LawDto.AtCommit.class, name = "atCommit"),
    @JsonSubTypes.Type(value = LawDto.NotRead.class, name = "notRead")
})
public sealed interface LawDto {

    /**
     * The law of the run that reports.
     *
     * @param type the discriminator, always {@code "ofRun"}
     */
    record OfRun(String type) implements LawDto {}

    /**
     * The law read at a commit.
     *
     * @param type the discriminator, always {@code "atCommit"}
     * @param commit the law commit's full id
     */
    record AtCommit(String type, String commit) implements LawDto {}

    /**
     * No law was read, so every limit is unknown.
     *
     * @param type the discriminator, always {@code "notRead"}
     * @param reason why, in one line
     */
    record NotRead(String type, String reason) implements LawDto {}
}
