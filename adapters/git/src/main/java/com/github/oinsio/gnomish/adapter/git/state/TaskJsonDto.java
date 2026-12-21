package com.github.oinsio.gnomish.adapter.git.state;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.github.oinsio.gnomish.DoNotMutate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The {@code task.json} v1 contract's top-level shape (design D3): identity,
 * origin, chronological decisions, the terminal {@code outcome}, and {@code
 * lastEscalation} kept separately so it survives an outcome reset on resume
 * (FR5).
 *
 * <p>No component carries a denial read position (FR10 of fix-egress-denial-channel, design
 * D10): a document written before that change may carry the read-position field, which
 * the reader ignores as any unknown field ({@link TaskStateJson#mapper()}), and the next rewrite
 * drops it.
 *
 * <p>{@code interruptedRoundDenials} is additive under contract v1 (FR16 of
 * fix-egress-denial-channel, design D16): absent reads as empty, and an empty list is not written,
 * so a task that never had a kept guard's denials keeps the document it had. Both withers carry it,
 * so a rewrite built from the tip's copy keeps it without a line of its own.
 *
 * <p>Implements FR3, FR4 of add-git-workflow; FR10, FR16 of fix-egress-denial-channel.
 *
 * @param version the task branch format's version, {@code 2} (design D3 of model-task-run-aggregate)
 * @param taskId the opaque task identifier
 * @param title the task's human title
 * @param body the task's human description
 * @param createdAt ISO-8601 UTC instant the task was created
 * @param baseCommit the commit the task branch was created from
 * @param decisions the chronological human decisions
 * @param outcome the terminal outcome, or {@code null} while a visit is in
 *     progress
 * @param lastEscalation the last escalation report, or {@code null} if the task
 *     was never escalated
 * @param trackerWritePending {@code true} when a terminal park outcome
 *     ({@code Escalated}/{@code Paused}) was recorded here but its tracker write
 *     has not been confirmed landed — the durable "tracker-write pending" marker
 *     reconcile-on-resume reads to complete an orphaned park (FR10 of
 *     add-claim-heartbeat); {@code null}/{@code false} means no park write is
 *     outstanding
 * @param baseRef the resolved ref {@code baseCommit} was resolved from, or {@code null} when
 *     unpinned — a legacy document written before the pin existed carries {@code baseCommit} alone
 *     (FR7 of add-base-ref-resolution); additive under contract v1
 * @param baseRule the wire token of the {@code BaseRule} tier that produced {@code baseRef}, or
 *     {@code null} when unpinned; always present together with {@code baseRef} (FR7 of
 *     add-base-ref-resolution)
 * @param baseKind the wire token of the {@code BaseRefKind} namespace origin held {@code baseRef}
 *     in, or {@code null} when the pin was written without one — the manual tier classifies
 *     nothing, and every document written before this field existed binds it to {@code null}, so
 *     resume classifies the name at resume time as it did before (D7 of add-base-ref-resolution,
 *     revised 2026-09-10); additive under contract v1, exactly like {@code baseRef}
 * @param interruptedRoundDenials the denials of rounds no record reports, each once by its identity,
 *     in the shape attempt denials have (FR16 of fix-egress-denial-channel); never null
 */
public record TaskJsonDto(
        int version,
        String taskId,
        String title,
        String body,
        String createdAt,
        String baseCommit,
        List<TaskDecisionDto> decisions,
        @Nullable TaskOutcomeDto outcome,
        @Nullable EscalationReportDto lastEscalation,
        @Nullable Boolean trackerWritePending,
        @Nullable String baseRef,
        @Nullable String baseRule,
        @Nullable String baseKind,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<StateDenialDto> interruptedRoundDenials) {

    public TaskJsonDto {
        interruptedRoundDenials = StateDenialMapper.absentAsEmpty(interruptedRoundDenials);
    }

    /**
     * This document with the tracker-write-pending marker set to {@code pending} and every other
     * field carried forward verbatim — the shape a marker rewrite needs (FR10 of
     * add-claim-heartbeat).
     *
     * <p>A wither rather than a re-listed canonical constructor at each rewrite site (design D8 of
     * fix-denial-attribution-durability): a positional rebuild silently drops whatever field the
     * contract gained since it was written.
     *
     * <p>PIT documented exception (`.claude/rules/testing.md`, JVMTI redefinition limit):
     * {@code @DoNotMutate} because PIT's Gregor engine crashes its own minion JVM (RUN_ERROR, not
     * a real test gap) mutating this record's wither on JDK 17+ (hcoles/pitest#1285, a JVMTI
     * RedefineClasses restriction on NestHost/NestMembers/Record attributes — not fixable via PIT
     * config). Preservation of every other field is asserted by {@code TaskJsonMapperSpec} and by
     * both lifecycle stores' marker-clearing specs.
     *
     * @param pending the new marker value, or {@code null} for "no park write outstanding"
     * @return this document with the marker replaced
     */
    @DoNotMutate
    public TaskJsonDto withTrackerWritePending(@Nullable Boolean pending) {
        return new TaskJsonDto(
                version,
                taskId,
                title,
                body,
                createdAt,
                baseCommit,
                decisions,
                outcome,
                lastEscalation,
                pending,
                baseRef,
                baseRule,
                baseKind,
                interruptedRoundDenials);
    }

    /**
     * This document with its interrupted-round denials replaced and every other field carried
     * forward verbatim — the denials commit's document (design D16 of fix-egress-denial-channel),
     * which keeps the registered outcome as written rather than rebuilding it from a domain value.
     *
     * @param denials the whole new list
     * @return this document with the list replaced
     */
    public TaskJsonDto withInterruptedRoundDenials(List<StateDenialDto> denials) {
        return new TaskJsonDto(
                version,
                taskId,
                title,
                body,
                createdAt,
                baseCommit,
                decisions,
                outcome,
                lastEscalation,
                trackerWritePending,
                baseRef,
                baseRule,
                baseKind,
                denials);
    }
}
