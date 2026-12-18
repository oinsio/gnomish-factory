package com.github.oinsio.gnomish.status.json;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.oinsio.gnomish.domain.engine.AttemptRecord;
import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.status.Outcome;
import com.github.oinsio.gnomish.status.StatusReport;
import com.github.oinsio.gnomish.untrustedtext.UntrustedExit;
import com.github.oinsio.gnomish.usage.wire.UsageSnapshotWire;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Maps a {@link StatusReport} to its JSON-contract DTO tree and serializes it —
 * the top-level entry point for status-report JSON rendering (task 6.5). Every
 * sealed domain type is mapped through an exhaustive switch with no {@code
 * default} arm, mirroring the domain's own exhaustive-switch idiom (e.g. {@code
 * CheckRef.of}): a new variant fails to compile here until
 * its mapping is added.
 *
 * <p>Annotated {@link UntrustedExit} for the same reason {@code AttemptMapper} and {@code
 * EscalationMapper} beside it are (design D2 of type-untrusted-text): {@code status.json} is a
 * parser's input, so the tracker's own words go into it byte for byte — rendering them here
 * would corrupt the document {@code ConsoleIO.printMachine} exists to keep verbatim.
 *
 * <p>Kept in sync with {@code com.github.oinsio.gnomish.adapter.git.state.StateJsonMapper}: both
 * write the one {@code type} word per {@link Position} variant by hand — {@code atStage} and
 * {@code awaitingApproval} with the stage, {@code pipelineEnd} with none ({@link PositionDto};
 * design D11 of model-task-run-aggregate). Neither document's word moves with the other's, and a
 * new variant gets its word in both. {@code :application} may not depend on {@code :adapters:git},
 * so the other end is named, not linked.
 *
 * <p>Implements FR11, M3 of add-manual-run; FR3 of type-untrusted-text; FR12 of
 * make-checkpoint-gate-durable; FR19, UX6 of fix-egress-denial-channel.
 */
@UntrustedExit
public final class StatusReportJsonMapper {

    private final ObjectMapper mapper;

    /** Builds a mapper backed by a fresh {@link StatusJson#mapper()} instance. */
    public StatusReportJsonMapper() {
        this.mapper = StatusJson.mapper();
    }

    /**
     * Serializes {@code report} as pretty-printed JSON matching the v1 contract.
     *
     * @param report the report to serialize; never null
     * @return the pretty-printed JSON document
     */
    public String serialize(StatusReport report) {
        try {
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(toDto(report));
        } catch (JsonProcessingException e) {
            // The DTO tree is plain data with no cyclic references or unsupported
            // types, so this is unreachable in practice; wrap rather than declare
            // a checked exception on every caller.
            throw new IllegalStateException("failed to serialize StatusReport", e);
        }
    }

    /**
     * Builds the JSON-contract DTO tree from {@code report}.
     *
     * @param report the report to map; never null
     * @return the equivalent DTO tree
     */
    public StatusReportDto toDto(StatusReport report) {
        return new StatusReportDto(
                1,
                new TaskDto(report.taskId(), report.title().raw()),
                toPosition(report),
                toOutcome(report.outcome()),
                toCurrentStage(report),
                UsageSnapshotWire.toDto(report.totals()),
                report.lastEscalation() == null ? null : EscalationMapper.toDto(report.lastEscalation()),
                toDecision(report.lastDecision()),
                // The task's own section, through the one finding shape: the identity stays out.
                AttemptMapper.toFindings(Denial.findings(report.interruptedRoundDenials())));
    }

    private static PositionDto toPosition(StatusReport report) {
        return switch (report.position()) {
            case Position.AtStage(String name) -> new PositionDto.AtStage("atStage", name);
            // FR12 of make-checkpoint-gate-durable: a gate is its own token, never "atStage".
            case Position.AwaitingApproval(String stage) -> new PositionDto.AwaitingApproval("awaitingApproval", stage);
            case Position.PipelineEnd() -> new PositionDto.PipelineEnd("pipelineEnd");
        };
    }

    private static @Nullable OutcomeDto toOutcome(@Nullable Outcome outcome) {
        if (outcome == null) {
            return null;
        }
        return switch (outcome) {
            case Outcome.Completed ignored -> new OutcomeDto.Completed("completed");
            case Outcome.Paused paused -> new OutcomeDto.Paused("paused", paused.passedStage());
            case Outcome.Escalated escalated ->
                new OutcomeDto.Escalated("escalated", EscalationMapper.toDto(escalated.report()));
            case Outcome.Aborted aborted ->
                new OutcomeDto.Aborted(
                        "aborted",
                        aborted.failedAt().toString(),
                        aborted.cause().raw());
        };
    }

    private static @Nullable CurrentStageDto toCurrentStage(StatusReport report) {
        if (report.currentStage() == null) {
            return null;
        }
        return new CurrentStageDto(report.attemptsUsed(), toAttempts(report.attempts()));
    }

    private static List<AttemptDto> toAttempts(List<AttemptRecord> attempts) {
        return attempts.stream().map(AttemptMapper::toDto).toList();
    }

    private static @Nullable DecisionDto toDecision(@Nullable Decision decision) {
        if (decision == null) {
            return null;
        }
        return new DecisionDto(
                decision.body(),
                decision.author(),
                decision.stage(),
                decision.time() == null ? null : decision.time().toString());
    }
}
