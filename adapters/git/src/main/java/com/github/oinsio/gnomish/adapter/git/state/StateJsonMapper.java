package com.github.oinsio.gnomish.adapter.git.state;

import com.github.oinsio.gnomish.app.port.git.UnsupportedStateFileVersionException;
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.domain.engine.AttemptRecord;
import com.github.oinsio.gnomish.domain.engine.CheckRef;
import com.github.oinsio.gnomish.domain.engine.PendingSignal;
import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.domain.engine.RoundToken;
import com.github.oinsio.gnomish.domain.engine.StageVisit;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.engine.TransitionCounts;
import com.github.oinsio.gnomish.domain.pipeline.Signal;
import com.github.oinsio.gnomish.domain.pipeline.SignalSource;
import com.github.oinsio.gnomish.untrustedtext.UntrustedExit;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import com.github.oinsio.gnomish.usage.wire.ParticipantUsageWire;
import com.github.oinsio.gnomish.usage.wire.UsageSnapshotWire;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Maps between the domain's {@link TaskState} tree and the {@code state.json} v1 DTO tree ({@link
 * StateJsonDto}) — the mapper counterpart of {@code status.json.AttemptMapper}, kept as a wholly
 * separate contract (design D5). Usage mapping goes through the one usage wire vocabulary's
 * mappers, {@link ParticipantUsageWire} and {@link UsageSnapshotWire} (FR16, FR17 of
 * define-executor-contract). Every sealed domain type is mapped through an exhaustive switch with
 * no {@code default} arm: a new variant fails to compile here until its mapping is added.
 *
 * <p>Unlike {@code task.json}'s mapper, {@link #fromDto(StateJsonDto)} rebuilds a full domain
 * {@link TaskState}: every field a {@code TaskState} needs is present on the wire. The one caveat
 * is {@link CheckRef#index()} — the checks list carries only a check's derived {@code label}, so
 * {@link #fromDto} reconstructs each {@code CheckRef} with index {@code 0} as a placeholder (as
 * {@code task.json}'s {@code EscalationReportDto.CannotVerify}); the root {@code pendingPolls}
 * array alone carries the index in full ({@link StatePendingPollMapper}, D21 of
 * migrate-verify-to-executor-contract). A check result maps through {@link StateCheckMapper}.
 *
 * <p>Implements FR3, FR4 of add-git-workflow; FR13 of define-executor-contract (the version pin,
 * through {@link StateExecutorVersionsMapper}); FR6, NFR-C1 of add-decision-arbiter (the stage's
 * consult count); FR1, FR2, FR4 of model-task-run-aggregate (the stage visit and the visit of each
 * round); FR6, FR11, NFR-R3 of add-signal-transitions (the transition counts, the entry reason of a
 * {@code signalled} visit and the pending signal at a gate).
 *
 * <p>The transition counts, the entry reason and the pending signal are written only when present
 * ({@link #toTransitions}, {@link StateVisitMapper#toDto}, {@link #toPendingSignal}; design D7, D12 of
 * add-signal-transitions): a state that took no signalled transition and holds no pending signal
 * writes exactly the bytes it wrote before them (NFR-R3), and a document without them reads as zero
 * counts and no pending signal. The counts are rebuilt from the recorded visits through {@link
 * TransitionCounts#recorded}, this class being its one caller; the per-rule and task counts written
 * beside the visits are checked against them, and a mismatch is a malformed state file. The source
 * words are {@link SignalSource#wire()}'s, read through {@link SignalSource#fromWire}.
 *
 * <p>A visit is written and read through {@link StateVisitMapper}, which owns its {@code openedBy}
 * words (design D11 of model-task-run-aggregate) and which {@code task.json}'s stopped-transition
 * report shares, so a visit has one wire form on the branch. Version 2 of the format records the visit in every
 * document and on every round (design D3): every state records a visit, since no {@link StageVisit}
 * without one exists, and a document without the field is refused on read by the DTO itself. No rule here reads a document of an earlier format: the version gate refuses it
 * (design D3, D15; G6 of model-task-run-aggregate).
 *
 * <p>Kept in sync with {@link com.github.oinsio.gnomish.status.json.StatusReportJsonMapper}: both
 * write the one {@code type} word per {@link Position} variant by hand — {@code atStage} and
 * {@code awaitingApproval} with the stage, {@code pipelineEnd} with none ({@link #toPosition}; design
 * D11 of model-task-run-aggregate). Neither document's word moves with the other's, and a new
 * variant gets its word in both.
 *
 * <p>An {@link UntrustedExit} (design D2 of type-untrusted-text): this writer carries untrusted
 * text to a machine medium, where the document's own encoding bounds it and a neutralized value
 * would corrupt the record. It is therefore one of the few classes that may read
 * {@code UntrustedText.raw()}; the reader on the other side mints the carrier back.
 */
@UntrustedExit
public final class StateJsonMapper {

    private StateJsonMapper() {}

    /**
     * Parses raw {@code state.json} text (e.g. a {@code git show} blob) into a
     * {@link StateJsonDto}, refusing an unsupported or missing {@code "version"}
     * before attempting to bind the rest of the document (FR4). Unknown fields
     * elsewhere are tolerated per {@link TaskStateJson#mapper()}.
     *
     * @param json the {@code state.json} text as it was read off the branch; never null
     * @return the parsed and version-gated DTO
     * @throws UnsupportedStateFileVersionException if {@code "version"} is
     *     missing or is not {@code 2}, the version of the task branch format
     */
    public static StateJsonDto readDto(UntrustedText json) {
        return StateFileVersionGate.readGated(
                TaskStateJson.mapper(), EnvelopePaths.STATE_FILE, json.raw(), StateJsonDto.class);
    }

    /**
     * Builds the {@code state.json} DTO tree from a domain {@link TaskState}. Nothing outside
     * the state is written beside it: the document carries no denial read position (FR10 of
     * fix-egress-denial-channel).
     *
     * @param state the task state to render; never null
     * @return the equivalent {@code state.json} DTO tree
     */
    public static StateJsonDto toDto(TaskState state) {
        return new StateJsonDto(
                StateFileVersionGate.VERSION,
                toPosition(state.position()),
                state.attemptsUsed(),
                state.attempts().stream().map(StateJsonMapper::toAttempt).toList(),
                UsageSnapshotWire.toDto(state.totals()),
                StateExecutorVersionsMapper.toDto(state.executorVersions()),
                StatePendingPollMapper.toDtos(state.pendingPolls()),
                state.consultsUsed(),
                StateVisitMapper.toDto(state.visit()),
                toTransitions(state.transitions()),
                toPendingSignal(state.pendingSignal()));
    }

    /**
     * Rebuilds the domain {@link TaskState} from a parsed {@code state.json} DTO tree, its visit and
     * every round's visit as recorded (design D3 of model-task-run-aggregate).
     *
     * @param dto the DTO tree to map; never null
     * @return the equivalent domain task state
     * @throws MalformedStateFileException if the {@code visit} field is not a recorded visit, the
     *     {@code transitions} field not recorded counts or the {@code pendingSignal} field not a
     *     recorded signal
     */
    public static TaskState fromDto(StateJsonDto dto) {
        return new TaskState(
                        fromPosition(dto.position()),
                        StateVisitMapper.fromDto(dto.visit(), EnvelopePaths.STATE_FILE, "visit"),
                        dto.attemptsUsed(),
                        dto.attempts().stream()
                                .map(StateJsonMapper::fromAttempt)
                                .toList(),
                        UsageSnapshotWire.fromDto(dto.totals()),
                        StateExecutorVersionsMapper.fromDto(dto.executorVersions()),
                        List.of(),
                        dto.consultsUsed(),
                        fromTransitions(dto.transitions()),
                        fromPendingSignal(dto.pendingSignal()))
                .withPendingPolls(StatePendingPollMapper.fromDtos(dto.pendingPolls()));
    }

    private static StatePositionDto toPosition(Position position) {
        return switch (position) {
            case Position.AtStage atStage -> new StatePositionDto.AtStage("atStage", atStage.name());
            // FR10 of make-checkpoint-gate-durable (design D5): the gate is its own token, version 1.
            case Position.AwaitingApproval gate ->
                new StatePositionDto.AwaitingApproval("awaitingApproval", gate.stage());
            case Position.PipelineEnd ignored -> new StatePositionDto.PipelineEnd("pipelineEnd");
        };
    }

    /**
     * Maps a wire position to the domain's — the one reading of the token, shared with the branch
     * classifier's facts (FR11 of make-checkpoint-gate-durable).
     *
     * @param dto the parsed {@code position} field; never null
     * @return the domain position
     * @throws IllegalArgumentException if a stage-naming position names a blank stage
     */
    public static Position fromPosition(StatePositionDto dto) {
        return switch (dto) {
            case StatePositionDto.AtStage atStage -> new Position.AtStage(atStage.stage());
            case StatePositionDto.AwaitingApproval gate -> new Position.AwaitingApproval(gate.stage());
            case StatePositionDto.PipelineEnd ignored -> new Position.PipelineEnd();
        };
    }

    private static StateAttemptDto toAttempt(AttemptRecord record) {
        RoundToken token = record.roundToken();
        return new StateAttemptDto(
                record.taskId(),
                record.stage(),
                token == null ? null : token.commit(),
                record.round(),
                record.result().wire(),
                record.startedAt().toString(),
                record.checkResults().stream().map(StateCheckMapper::toDto).toList(),
                StateDenialMapper.toDtos(record.denials()),
                ParticipantUsageWire.toDtos(record.usage()),
                StateStopMapper.toDto(record.stop()),
                record.visit());
    }

    /**
     * Rebuilds one domain {@link AttemptRecord} from its {@code state.json} DTO — the same
     * mapping {@link #fromDto(StateJsonDto)} applies to every element of {@code attempts},
     * exposed because the usage-history walk reconstructs rounds one at a time as it diffs
     * successive commits, and its port-level rows carry the domain record rather than this
     * package's wire DTO (FR12b, design D12 of split-into-modules). The round's identity is read as
     * written, never filled in: a missing {@code taskId} or {@code stage} is refused by the record,
     * and the token goes back through the one parse {@link RoundToken#of} (FR14 of
     * define-executor-contract). A round with no {@code usage} entry is refused, never read as a
     * round that consumed nothing: every executed round records the entry of the executor that ran
     * it (FR17 of define-executor-contract).
     *
     * @param dto the per-attempt DTO to map; never null
     * @return the equivalent domain attempt record
     * @throws IllegalArgumentException if the attempt carries no usage entry, or names a negative
     *     visit, which the record refuses
     */
    public static AttemptRecord fromAttempt(StateAttemptDto dto) {
        if (dto.usage().isEmpty()) {
            throw new IllegalArgumentException("state.json attempt " + dto.round() + " carries no usage entry");
        }
        String token = dto.roundToken();
        return new AttemptRecord(
                dto.taskId(),
                dto.stage(),
                token == null ? null : RoundToken.of(token),
                dto.round(),
                fromResult(dto.result()),
                Instant.parse(dto.startedAt()),
                dto.checks().stream().map(StateCheckMapper::fromDto).toList(),
                ParticipantUsageWire.fromDtos(dto.usage()),
                StateDenialMapper.fromDtos(dto.denials()),
                StateStopMapper.fromDto(dto.stop()),
                dto.visit());
    }

    /**
     * The wire counts of {@code counts}: none for a task that took no signalled transition in its
     * life, so its document carries no {@code transitions} (NFR-R3). A task whose working counts a
     * human act reset still writes its lifetime total.
     */
    private static @Nullable StateTransitionsDto toTransitions(TransitionCounts counts) {
        if (counts.lifetime() == 0) {
            return null;
        }
        return new StateTransitionsDto(
                toRuleCounts(counts),
                counts.task(),
                counts.lifetime(),
                counts.sinceHumanAct().stream().map(StateVisitMapper::toDto).toList());
    }

    private static List<StateTransitionsDto.RuleCount> toRuleCounts(TransitionCounts counts) {
        return counts.perRule().entrySet().stream()
                .map(entry -> new StateTransitionsDto.RuleCount(
                        entry.getKey().stage(), entry.getKey().signal().name(), entry.getValue()))
                .toList();
    }

    /**
     * The domain counts {@code dto} records: zero counts when the document carries none (NFR-R3),
     * otherwise rebuilt from the recorded visits and the lifetime total, with the per-rule and task
     * counts written beside them checked against the visits.
     *
     * @throws MalformedStateFileException if a field is missing, a visit is not a recorded transition,
     *     or a written count is not the count of the visits
     */
    private static TransitionCounts fromTransitions(@Nullable StateTransitionsDto dto) {
        if (dto == null) {
            return TransitionCounts.none();
        }
        var recordedVisits = present(dto.sinceHumanAct(), "transitions.sinceHumanAct");
        var visits = new ArrayList<StageVisit>();
        for (int i = 0; i < recordedVisits.size(); i++) {
            visits.add(StateVisitMapper.fromDto(
                    recordedVisits.get(i), EnvelopePaths.STATE_FILE, "transitions.sinceHumanAct[" + i + "]"));
        }
        TransitionCounts counts;
        try {
            counts = TransitionCounts.recorded(visits, dto.lifetime());
        } catch (IllegalArgumentException e) {
            throw malformed("transitions are not recorded counts: " + e.getMessage());
        }
        if (dto.task() != counts.task()) {
            throw malformed("transitions.task is not the number of transitions.sinceHumanAct");
        }
        if (!toRuleCounts(counts).equals(present(dto.perRule(), "transitions.perRule"))) {
            throw malformed("transitions.perRule is not the count of each rule in transitions.sinceHumanAct");
        }
        return counts;
    }

    /** The wire pending signal; none when the state holds none (NFR-R3). */
    private static @Nullable StatePendingSignalDto toPendingSignal(Optional<PendingSignal> pending) {
        return pending.map(held -> new StatePendingSignalDto(
                        held.signal().name(), held.source().wire()))
                .orElse(null);
    }

    private static Optional<PendingSignal> fromPendingSignal(@Nullable StatePendingSignalDto dto) {
        if (dto == null) {
            return Optional.empty();
        }
        return Optional.of(new PendingSignal(
                new Signal(present(dto.signal(), "pendingSignal.signal")),
                StateVisitMapper.source(dto.source(), EnvelopePaths.STATE_FILE, "pendingSignal.source")));
    }

    private static <T> T present(@Nullable T value, String field) {
        if (value == null) {
            throw malformed(field + " is missing");
        }
        return value;
    }

    private static MalformedStateFileException malformed(String detail) {
        return new MalformedStateFileException(EnvelopePaths.STATE_FILE, detail);
    }

    private static AttemptRecord.Result fromResult(String result) {
        return AttemptRecord.Result.fromWire(result)
                .orElseThrow(() -> new IllegalArgumentException("Unknown AttemptRecord.Result: " + result));
    }
}
