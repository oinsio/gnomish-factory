package com.github.oinsio.gnomish.status.json;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

/**
 * The JSON contract's {@code pendingSignal.approvalLeadsTo} (design D21 of add-signal-transitions):
 * a position in the form of the document's {@code position} section, or the reason there is none to
 * show.
 *
 * <p>Implements FR16, UX4 of add-signal-transitions.
 */
@JsonTypeInfo(
        use = JsonTypeInfo.Id.NAME,
        include = JsonTypeInfo.As.EXISTING_PROPERTY,
        property = "type",
        visible = true)
@JsonSubTypes({
    @JsonSubTypes.Type(value = PositionDto.AtStage.class, name = "atStage"),
    @JsonSubTypes.Type(value = PositionDto.AwaitingApproval.class, name = "awaitingApproval"),
    @JsonSubTypes.Type(value = PositionDto.PipelineEnd.class, name = "pipelineEnd"),
    @JsonSubTypes.Type(value = ApprovalTargetDto.Unknown.class, name = "unknown"),
    @JsonSubTypes.Type(value = ApprovalTargetDto.RuleGone.class, name = "ruleGone")
})
public sealed interface ApprovalTargetDto permits PositionDto, ApprovalTargetDto.Unknown, ApprovalTargetDto.RuleGone {

    /**
     * The law was not read.
     *
     * @param type the discriminator, always {@code "unknown"}
     */
    record Unknown(String type) implements ApprovalTargetDto {}

    /**
     * The law no longer holds the rule the pending signal needs.
     *
     * @param type the discriminator, always {@code "ruleGone"}
     */
    record RuleGone(String type) implements ApprovalTargetDto {}
}
