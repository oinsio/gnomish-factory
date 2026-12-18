package com.github.oinsio.gnomish.adapter.git.state;

import com.github.oinsio.gnomish.app.port.git.BasePin;
import com.github.oinsio.gnomish.app.port.git.BaseRefKind;
import com.github.oinsio.gnomish.app.port.git.TaskRecord;
import com.github.oinsio.gnomish.app.port.git.UnsupportedStateFileVersionException;
import com.github.oinsio.gnomish.baseref.BaseRule;
import com.github.oinsio.gnomish.domain.branch.EnvelopePaths;
import com.github.oinsio.gnomish.domain.engine.Decision;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.RecordedOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskContext;
import com.github.oinsio.gnomish.domain.engine.TaskOutcome;
import com.github.oinsio.gnomish.domain.engine.TaskRun;
import com.github.oinsio.gnomish.untrustedtext.UntrustedExit;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Maps between the domain's task-lifecycle types ({@link TaskContext}, {@link
 * Decision}, {@link TaskOutcome}, {@link EscalationReport}) and the {@code
 * task.json} v1 DTO tree ({@link TaskJsonDto}) — the mapper counterpart of
 * {@code status.json.StatusReportJsonMapper}, kept as a wholly separate contract
 * (design D5). Every sealed domain type is mapped through an exhaustive switch
 * with no {@code default} arm: a new variant fails to compile here until its
 * mapping is added.
 *
 * <p>Implements FR3, FR4 of add-git-workflow.
 *
 * <p>An {@link UntrustedExit} (design D2 of type-untrusted-text): this writer carries untrusted
 * text to a machine medium, where the document's own encoding bounds it and a neutralized value
 * would corrupt the record. It is therefore one of the few classes that may read
 * {@code UntrustedText.raw()}; the reader on the other side mints the carrier back.
 */
@UntrustedExit
public final class TaskJsonMapper {

    private TaskJsonMapper() {}

    /**
     * Parses raw {@code task.json} text (e.g. a {@code git show} blob) into a
     * {@link TaskJsonDto}, refusing an unsupported or missing {@code "version"}
     * before attempting to bind the rest of the document (FR4). Unknown fields
     * elsewhere are tolerated per {@link TaskStateJson#mapper()}.
     *
     * <p>A bound document is then held to the one content rule this reader owns: a pinned {@code
     * baseRef} must be a well-formed ref name. The pin is the name a resume narrow-fetches, and it
     * was written by another instance into a branch a human can push to, so it is checked where it
     * enters the process — refused, never escaped — and a malformed one becomes the corrupt branch
     * shape naming this document, before any fetch could carry it to origin (NFR-S3 of
     * add-base-ref-resolution, task 12.2).
     *
     * @param json the {@code task.json} text as it was read off the branch; never null
     * @return the parsed and version-gated DTO
     * @throws UnsupportedStateFileVersionException if {@code "version"} is
     *     missing or is not {@code 1}
     * @throws MalformedStateFileException if the document pins a {@code baseRef} that is not a
     *     well-formed ref name
     */
    public static TaskJsonDto readDto(UntrustedText json) {
        TaskJsonDto dto = StateFileVersionGate.readGated(
                TaskStateJson.mapper(), EnvelopePaths.TASK_FILE, json.raw(), 1, TaskJsonDto.class);
        PinnedRefGate.check(dto.baseRef());
        return dto;
    }

    /**
     * Builds the {@code task.json} DTO tree a write commits: everything {@code carried} holds that
     * no write decides — the context, the base commit, the creation time, the pin and the
     * interrupted-round denials — and the three components this write decides. A rewrite hands the
     * record it read back whole, so it cannot drop a component it does not decide without building
     * a record that lacks it (design D16 of fix-egress-denial-channel); the first write builds one
     * with an empty list. The record's own outcome, last escalation and marker are not read.
     *
     * @param carried the record the write carries over; never null
     * @param outcome the terminal outcome, or {@code null} while a visit is in progress
     * @param lastEscalation the last escalation report, or {@code null} if the task was never
     *     escalated
     * @param trackerWritePending {@code true} to record the durable "tracker-write pending" marker
     *     for a terminal park whose tracker write has not confirmed (FR10 of add-claim-heartbeat);
     *     {@code false} to leave no marker
     * @return the equivalent {@code task.json} DTO tree
     */
    public static TaskJsonDto toDto(
            TaskRecord carried,
            @Nullable TaskOutcome outcome,
            @Nullable EscalationReport lastEscalation,
            boolean trackerWritePending) {
        TaskContext context = carried.context();
        BasePin basePin = carried.pin();
        return new TaskJsonDto(
                1,
                context.taskId(),
                context.title().raw(),
                context.body().raw(),
                carried.createdAt().toString(),
                carried.baseCommit(),
                TaskDecisionMapper.toDtos(context.decisions()),
                outcome == null ? null : toOutcome(outcome, context.decisions()),
                lastEscalation == null ? null : TaskEscalationMapper.toDto(lastEscalation, context.decisions()),
                trackerWritePending ? Boolean.TRUE : null,
                basePin.ref(),
                basePin.rule() == null ? null : basePin.rule().wireValue(),
                basePin.kind() == null ? null : basePin.kind().wireValue(),
                StateDenialMapper.toDtos(carried.interruptedRoundDenials()));
    }

    /**
     * Builds the {@code task.json} DTO tree a lifecycle write commits for the task run its event
     * left (design D17 of model-task-run-aggregate): the facts of the task's birth and the
     * interrupted-round denials from {@code birth}, the document the write read, and every other
     * field from {@code run} — its context with the decisions, its outcome, its last escalation and
     * its mark. The run decides those; this method decides nothing.
     *
     * @param birth the record the write read off the registered commit; never null
     * @param run the task run the event left; never null
     * @return the equivalent {@code task.json} DTO tree
     */
    public static TaskJsonDto toDto(TaskRecord birth, TaskRun run) {
        TaskContext context = run.context();
        BasePin basePin = birth.pin();
        RecordedOutcome outcome = run.outcome();
        EscalationReport lastEscalation = run.lastEscalation();
        return new TaskJsonDto(
                1,
                context.taskId(),
                context.title().raw(),
                context.body().raw(),
                birth.createdAt().toString(),
                birth.baseCommit(),
                TaskDecisionMapper.toDtos(context.decisions()),
                outcome == null ? null : toOutcome(outcome, context.decisions()),
                lastEscalation == null ? null : TaskEscalationMapper.toDto(lastEscalation, context.decisions()),
                run.trackerWriteOwed() ? Boolean.TRUE : null,
                basePin.ref(),
                basePin.rule() == null ? null : basePin.rule().wireValue(),
                basePin.kind() == null ? null : basePin.kind().wireValue(),
                StateDenialMapper.toDtos(birth.interruptedRoundDenials()));
    }

    /**
     * Rebuilds the port-level pieces bundled in {@link TaskRecord} from a parsed
     * {@code task.json} DTO tree. {@code outcome} maps onto {@link RecordedOutcome}
     * rather than round-tripping into {@link TaskOutcome}: that domain type carries
     * data {@code task.json} alone does not have (its {@code finalState}, sourced
     * from {@code state.json} — task 1.3's contract — and {@code Aborted.failedAt}'s
     * structured {@link com.github.oinsio.gnomish.domain.engine.AttemptKey}, which
     * the wire format renders only as an opaque label). Reconstructing a full domain
     * outcome from {@code task.json} alone belongs to whichever caller later joins
     * it with {@code state.json}. {@code lastEscalation}, by contrast, does round-trip
     * fully into the domain {@link EscalationReport}.
     *
     * @param dto the DTO tree to map; never null
     * @return the equivalent port-level pieces, bundled
     */
    public static TaskRecord fromDto(TaskJsonDto dto) {
        // The branch-document re-mint (design D3): the title and body come back as the branch's
        // text — what matters is that another instance wrote the document they were lifted from.
        TaskContext context = new TaskContext(
                dto.taskId(),
                UntrustedText.branchDocument(dto.title()),
                UntrustedText.branchDocument(dto.body()),
                TaskDecisionMapper.fromDtos(dto.decisions()));
        // A spent cap's numbers are resolved against the list just read (D17, task 7.1b).
        List<Decision> decisions = context.decisions();
        EscalationReport lastEscalation =
                dto.lastEscalation() == null ? null : TaskEscalationMapper.fromDto(dto.lastEscalation(), decisions);
        // A legacy baseCommit-only document carries no pin field at all: it reads as unpinned
        // rather than guessing a rule (FR7 of add-base-ref-resolution). The kind is separately
        // optional — a pin written before it existed, or by the manual tier which classifies
        // nothing, carries ref and rule without it (D7, revised 2026-09-10).
        BaseRule baseRule = dto.baseRule() == null ? null : BaseRule.fromWire(dto.baseRule());
        BasePin pin = new BasePin(dto.baseRef(), BaseRefKind.fromWire(dto.baseKind()), baseRule);
        return new TaskRecord(
                context,
                dto.baseCommit(),
                Instant.parse(dto.createdAt()),
                dto.outcome() == null ? null : fromOutcome(dto.outcome(), decisions),
                lastEscalation,
                Boolean.TRUE.equals(dto.trackerWritePending()),
                pin,
                StateDenialMapper.fromDtos(dto.interruptedRoundDenials()));
    }

    private static TaskOutcomeDto toOutcome(TaskOutcome outcome, List<Decision> decisions) {
        return switch (outcome) {
            case TaskOutcome.Completed ignored -> new TaskOutcomeDto.Completed("completed");
            case TaskOutcome.Paused paused -> new TaskOutcomeDto.Paused("paused", paused.passedStage());
            case TaskOutcome.Escalated escalated ->
                new TaskOutcomeDto.Escalated("escalated", TaskEscalationMapper.toDto(escalated.report(), decisions));
            case TaskOutcome.Aborted aborted ->
                new TaskOutcomeDto.Aborted(
                        "aborted",
                        aborted.failedAt().toString(),
                        aborted.cause().raw());
        };
    }

    /** The recorded form's wire DTO: the same four kinds as {@link #toOutcome(TaskOutcome, List)}. */
    private static TaskOutcomeDto toOutcome(RecordedOutcome outcome, List<Decision> decisions) {
        return switch (outcome) {
            case RecordedOutcome.Completed ignored -> new TaskOutcomeDto.Completed("completed");
            case RecordedOutcome.Paused paused -> new TaskOutcomeDto.Paused("paused", paused.passedStage());
            case RecordedOutcome.Escalated escalated ->
                new TaskOutcomeDto.Escalated("escalated", TaskEscalationMapper.toDto(escalated.report(), decisions));
            case RecordedOutcome.Aborted aborted ->
                new TaskOutcomeDto.Aborted(
                        "aborted", aborted.failedAt(), aborted.cause().raw());
        };
    }

    /**
     * Maps the {@code task.json} outcome DTO onto its port-level counterpart, dropping the wire
     * discriminator the DTO carries for Jackson's benefit — nothing above this adapter reads it
     * (FR12b, design D12 of split-into-modules).
     */
    private static RecordedOutcome fromOutcome(TaskOutcomeDto dto, List<Decision> decisions) {
        return switch (dto) {
            case TaskOutcomeDto.Completed ignored -> new RecordedOutcome.Completed();
            case TaskOutcomeDto.Paused paused -> new RecordedOutcome.Paused(paused.passedStage());
            case TaskOutcomeDto.Escalated escalated ->
                new RecordedOutcome.Escalated(TaskEscalationMapper.fromDto(escalated.report(), decisions));
            case TaskOutcomeDto.Aborted aborted ->
                // The branch-document re-mint (design D3): the cause comes back as the branch's
                // text, whatever medium first produced the trace it renders.
                new RecordedOutcome.Aborted(aborted.failedAt(), UntrustedText.branchDocument(aborted.cause()));
        };
    }
}
