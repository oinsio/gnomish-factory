package com.github.oinsio.gnomish.adapter.git.state;

import com.github.oinsio.gnomish.app.port.git.UnsupportedStateFileVersionException;
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.domain.engine.AttemptRecord;
import com.github.oinsio.gnomish.domain.engine.CheckRef;
import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.domain.engine.RoundToken;
import com.github.oinsio.gnomish.domain.engine.StageVisit;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.domain.engine.VisitOpening;
import com.github.oinsio.gnomish.untrustedtext.UntrustedExit;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import com.github.oinsio.gnomish.usage.wire.ParticipantUsageWire;
import com.github.oinsio.gnomish.usage.wire.UsageSnapshotWire;
import java.time.Instant;
import java.util.List;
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
 * consult count); FR1, FR2, FR4, NFR-R2 of model-task-run-aggregate (the stage visit, the visit of
 * each round, the legacy read).
 *
 * <p>The visit's {@code openedBy} words have one writer and one reader, both here ({@link
 * #toVisit}, {@link #fromVisit}; design D11 of model-task-run-aggregate): a persisted format, so a
 * word is never renamed with its constant. A state that records no visit, {@link
 * StageVisit#UNRECORDED}, writes no {@code visit} field and a round of visit 0 none either, so their
 * documents are the ones written before the fields existed (design D3); an absent field reads back
 * so.
 *
 * <p>Kept in sync with {@link com.github.oinsio.gnomish.status.json.StatusReportJsonMapper}: both
 * write the one {@code type} word per {@link Position} variant by hand — {@code atStage} and
 * {@code awaitingApproval} with the stage, {@code pipelineEnd} with none ({@link #toPosition}; design
 * D11 of model-task-run-aggregate). Neither document's word moves with the other's, and a new
 * variant gets its word in both.
 *
 * <p>A document with no {@code visit} field is a <em>legacy record</em>, and {@link #fromDto} reads
 * it once with the rule the engine applied before the visit was recorded (design D3, D12 of
 * model-task-run-aggregate): when its last round passed and the position is not a gate, its rounds
 * are the closed visit's, stamped {@link AttemptRecord#CLOSED_UNRECORDED_VISIT}, so the start of
 * the stage drops them; otherwise they are the current visit's, of visit 0. {@link #legacyRounds}
 * is the one place outside the round writers that asks whether a round passed, the exemption that
 * design D12 grants in {@code VisitRecordBoundarySpec}, removed by the change that raises the state
 * file version. The stamp is a reading only: a round of the closed visit is written as a round of
 * no visit, so a legacy record writes back the document it was read from.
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
     *     missing or is not {@code 1}
     */
    public static StateJsonDto readDto(UntrustedText json) {
        return StateFileVersionGate.readGated(
                TaskStateJson.mapper(), EnvelopePaths.STATE_FILE, json.raw(), 1, StateJsonDto.class);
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
                1,
                toPosition(state.position()),
                state.attemptsUsed(),
                state.attempts().stream().map(StateJsonMapper::toAttempt).toList(),
                UsageSnapshotWire.toDto(state.totals()),
                StateExecutorVersionsMapper.toDto(state.executorVersions()),
                StatePendingPollMapper.toDtos(state.pendingPolls()),
                state.consultsUsed(),
                toVisit(state.visit()));
    }

    /**
     * Rebuilds the domain {@link TaskState} from a parsed {@code state.json}
     * DTO tree; a document with no {@code visit} field is read as a legacy record ({@link
     * #legacyRounds}, design D3 of model-task-run-aggregate).
     *
     * @param dto the DTO tree to map; never null
     * @return the equivalent domain task state
     * @throws MalformedStateFileException if the {@code visit} field is not a recorded visit
     */
    public static TaskState fromDto(StateJsonDto dto) {
        Position position = fromPosition(dto.position());
        List<AttemptRecord> rounds =
                dto.attempts().stream().map(StateJsonMapper::fromAttempt).toList();
        return new TaskState(
                        position,
                        fromVisit(dto.visit()),
                        dto.attemptsUsed(),
                        dto.visit() == null ? legacyRounds(position, rounds) : rounds,
                        UsageSnapshotWire.fromDto(dto.totals()),
                        StateExecutorVersionsMapper.fromDto(dto.executorVersions()),
                        List.of(),
                        dto.consultsUsed())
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
                wireVisit(record.visit()));
    }

    /**
     * The visit number a round is written with: its own, except a round of the visit a legacy record
     * closed, which is written as a round of no visit, 0, so the document is the one it was read from
     * (design D3 of model-task-run-aggregate).
     */
    private static int wireVisit(int visit) {
        return visit == AttemptRecord.CLOSED_UNRECORDED_VISIT ? 0 : visit;
    }

    /**
     * The rounds of a legacy record, which names no visit: the closed visit's when the last of them
     * passed and the position is not a gate, otherwise the current visit's, as read (design D3 of
     * model-task-run-aggregate; FR4 of harden-task-branch-contract). The one survivor of the {@code
     * PASSED} test outside the round writers, removed by the change that raises the state file
     * version (design D12).
     */
    private static List<AttemptRecord> legacyRounds(Position position, List<AttemptRecord> rounds) {
        if (position instanceof Position.AwaitingApproval
                || rounds.isEmpty()
                || rounds.getLast().result() != AttemptRecord.Result.PASSED) {
            return rounds;
        }
        return rounds.stream()
                .map(round -> round.inVisit(AttemptRecord.CLOSED_UNRECORDED_VISIT))
                .toList();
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
     *     visit: only the legacy read stamps a round as the closed visit's ({@link #fromDto})
     */
    public static AttemptRecord fromAttempt(StateAttemptDto dto) {
        if (dto.usage().isEmpty()) {
            throw new IllegalArgumentException("state.json attempt " + dto.round() + " carries no usage entry");
        }
        if (dto.visit() < 0) {
            throw new IllegalArgumentException("state.json attempt " + dto.round() + " names a negative visit");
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

    /** The wire visit of {@code visit}; {@code null}, so it is omitted, for a state that records none. */
    private static @Nullable StateVisitDto toVisit(StageVisit visit) {
        if (visit.equals(StageVisit.UNRECORDED)) {
            return null;
        }
        return new StateVisitDto(visit.number(), word(visit.opening()));
    }

    /**
     * The domain visit {@code dto} names: {@link StageVisit#UNRECORDED} when the field is absent,
     * otherwise its number and the opening its word names, refused when either is not a recorded
     * visit's. Public for {@code BranchTipFactsReader}, which reads the opening off the same
     * document (design D4 of model-task-run-aggregate).
     *
     * @param dto the wire visit; {@code null} when the document carries none
     * @return the domain visit; never null
     * @throws MalformedStateFileException if {@code dto} is not a recorded visit
     */
    public static StageVisit fromVisit(@Nullable StateVisitDto dto) {
        if (dto == null) {
            return StageVisit.UNRECORDED;
        }
        VisitOpening opening = opening(dto.openedBy());
        try {
            return new StageVisit(dto.number(), opening);
        } catch (IllegalArgumentException e) {
            throw new MalformedStateFileException(
                    EnvelopePaths.STATE_FILE, "visit is not a recorded visit: " + e.getMessage());
        }
    }

    /**
     * The one writer of the opening words. {@link VisitOpening#UNRECORDED} has none: a state that
     * records no visit writes no {@code visit} field ({@link #toVisit}).
     */
    private static String word(VisitOpening opening) {
        return switch (opening) {
            case STARTED -> "started";
            case ADVANCED -> "advanced";
            case APPROVED -> "approved";
            case DECIDED -> "decided";
            case RESUMED -> "resumed";
            case UNRECORDED -> throw new IllegalStateException("the unrecorded visit has no opening word");
        };
    }

    /**
     * The one reader of the opening words: the opening {@link #word} spells as {@code token},
     * compared exactly. The word is not carried into the refusal: it is branch content.
     */
    private static VisitOpening opening(@Nullable String token) {
        for (VisitOpening opening : VisitOpening.values()) {
            if (opening != VisitOpening.UNRECORDED && word(opening).equals(token)) {
                return opening;
            }
        }
        throw new MalformedStateFileException(EnvelopePaths.STATE_FILE, "visit.openedBy names no visit opening");
    }

    private static AttemptRecord.Result fromResult(String result) {
        return AttemptRecord.Result.fromWire(result)
                .orElseThrow(() -> new IllegalArgumentException("Unknown AttemptRecord.Result: " + result));
    }
}
