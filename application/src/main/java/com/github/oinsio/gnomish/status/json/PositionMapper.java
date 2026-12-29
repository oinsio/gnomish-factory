package com.github.oinsio.gnomish.status.json;

import com.github.oinsio.gnomish.domain.engine.Position;

/**
 * Maps a {@link Position} to its JSON-contract form, for the document's {@code position} section and
 * for the position an approval leads to, by an exhaustive switch with no {@code default} arm.
 *
 * <p>Kept in sync with {@code com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper}: both
 * write the one {@code type} word per {@link Position} variant by hand — {@code atStage} and
 * {@code awaitingApproval} with the stage, {@code pipelineEnd} with none ({@link PositionDto};
 * design D11 of model-task-run-aggregate). Neither document's word moves with the other's, and a
 * new variant gets its word in both. {@code :application} may not depend on {@code :adapters:git},
 * so the other end is named, not linked.
 *
 * <p>Implements FR12 of make-checkpoint-gate-durable; FR16 of add-signal-transitions.
 */
public final class PositionMapper {

    private PositionMapper() {}

    static PositionDto toDto(Position position) {
        return switch (position) {
            case Position.AtStage(String name) -> new PositionDto.AtStage("atStage", name);
            // FR12 of make-checkpoint-gate-durable: a gate is its own token, never "atStage".
            case Position.AwaitingApproval(String stage) -> new PositionDto.AwaitingApproval("awaitingApproval", stage);
            case Position.PipelineEnd() -> new PositionDto.PipelineEnd("pipelineEnd");
        };
    }
}
