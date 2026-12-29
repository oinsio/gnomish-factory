package com.github.oinsio.gnomish.status.json;

import com.github.oinsio.gnomish.domain.engine.EntryReason;
import com.github.oinsio.gnomish.domain.engine.Position;
import com.github.oinsio.gnomish.domain.engine.StageVisit;
import com.github.oinsio.gnomish.status.LawSection;
import com.github.oinsio.gnomish.status.StatusLawReading;
import com.github.oinsio.gnomish.status.StatusStanding;
import org.jspecify.annotations.Nullable;

/**
 * Maps the visit and the transitions of a status report into the JSON contract: {@code
 * currentStage.visit}, {@code law}, {@code transitions} and {@code pendingSignal} (design D21 of
 * add-signal-transitions), each sealed type by an exhaustive switch with no {@code default} arm.
 *
 * <p>The reason the law was not read leaves through the carrier's one-line exit, unlike the raw
 * texts its sibling mappers write: the field is one line by contract, whatever git or a
 * configuration error printed.
 *
 * <p>Implements FR16, UX4 of add-signal-transitions.
 */
final class StandingMapper {

    private StandingMapper() {}

    /** The visit as recorded: the entry reason stands beside the opening, also when a later visit kept it. */
    static VisitDto visit(StageVisit visit) {
        EntryReason reason = visit.reason();
        String opening = visit.opening().wire();
        return reason == null
                ? new VisitDto(visit.number(), opening, null, null)
                : new VisitDto(
                        visit.number(),
                        opening,
                        new EscalationDto.Rule(
                                reason.rule().stage(), reason.rule().signal().name()),
                        reason.source().wire());
    }

    /** The {@code law} section, or {@code null}, which the document omits, when nothing it shows was read from the law. */
    static @Nullable LawDto law(StatusStanding standing) {
        return LawSection.of(standing).map(StandingMapper::reading).orElse(null);
    }

    /** The {@code transitions} section, or {@code null}, which the document omits, for a task that took none. */
    static @Nullable TransitionsDto transitions(StatusStanding standing) {
        if (!standing.anyTransition()) {
            return null;
        }
        return new TransitionsDto(
                standing.rules().stream().map(StandingMapper::rule).toList(),
                new TransitionsDto.TaskCount(standing.taskCount(), limit(standing.taskLimit())),
                standing.lifetime());
    }

    /** The {@code pendingSignal} section, or {@code null}, which the document omits, when none is recorded. */
    static @Nullable PendingSignalDto pendingSignal(StatusStanding standing) {
        return standing.gate()
                .map(gate -> new PendingSignalDto(
                        gate.signal().signal().name(), gate.signal().source().wire(), approval(gate.approval())))
                .orElse(null);
    }

    private static LawDto reading(StatusLawReading law) {
        return switch (law) {
            case StatusLawReading.OfRun(var definition) -> new LawDto.OfRun("ofRun");
            case StatusLawReading.AtCommit(var definition, var commit) -> new LawDto.AtCommit("atCommit", commit.hex());
            case StatusLawReading.NotRead(var reason) -> new LawDto.NotRead("notRead", reason.forLog());
        };
    }

    private static TransitionsDto.RuleCount rule(StatusStanding.RuleCount counted) {
        return new TransitionsDto.RuleCount(
                counted.rule().stage(), counted.rule().signal().name(), counted.count(), limit(counted.limit()));
    }

    private static LimitDto limit(StatusStanding.Limit limit) {
        return switch (limit) {
            case StatusStanding.Limit.Known(int value) -> new LimitDto.Known("known", value);
            case StatusStanding.Limit.Unknown() -> new LimitDto.Unknown("unknown");
            case StatusStanding.Limit.RuleGone() -> new LimitDto.RuleGone("ruleGone");
        };
    }

    private static ApprovalTargetDto approval(StatusStanding.Approval approval) {
        return switch (approval) {
            case StatusStanding.Approval.Leads(Position position) -> PositionMapper.toDto(position);
            case StatusStanding.Approval.Unknown() -> new ApprovalTargetDto.Unknown("unknown");
            case StatusStanding.Approval.RuleGone() -> new ApprovalTargetDto.RuleGone("ruleGone");
        };
    }
}
