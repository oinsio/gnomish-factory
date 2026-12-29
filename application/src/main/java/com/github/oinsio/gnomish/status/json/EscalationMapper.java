package com.github.oinsio.gnomish.status.json;

import com.github.oinsio.gnomish.domain.engine.Denial;
import com.github.oinsio.gnomish.domain.engine.EntryReason;
import com.github.oinsio.gnomish.domain.engine.EscalationKind;
import com.github.oinsio.gnomish.domain.engine.EscalationReport;
import com.github.oinsio.gnomish.domain.engine.MismatchCause;
import com.github.oinsio.gnomish.domain.engine.RuleRef;
import com.github.oinsio.gnomish.domain.engine.StageVisit;
import com.github.oinsio.gnomish.domain.engine.VerdictAnswer;
import com.github.oinsio.gnomish.untrustedtext.UntrustedExit;
import java.util.Objects;

/**
 * Maps the domain's {@link EscalationReport} sealed variants into {@link
 * EscalationDto} (task 6.5), by an exhaustive switch with no {@code default} arm.
 * {@code stage}/{@code at} render {@code null} for every variant: neither field
 * exists on {@code EscalationReport} itself, and no plumbing reachable from a
 * {@code StatusReport} (the report or the {@code AttemptRecord}/{@code
 * AttemptKey} history) attaches a stage name or instant to an escalation — see {@link EscalationDto}'s type-level note.
 *
 * <p>Annotated {@link UntrustedExit} for the same reason {@link AttemptMapper} is (design D2 of
 * type-untrusted-text): {@code status.json} is the machine plane, read by a parser rather than by
 * a person, so an escalation's carried text is written byte for byte — rendering it here would
 * corrupt the document {@code ConsoleIO.printMachine} exists to keep verbatim. The exit is the
 * document, not a helper: nothing outside this switch reads a carrier through it.
 *
 * <p>The {@code type} of every variant is {@link EscalationKind#word(EscalationReport)}, the one
 * owner of the kind's word, which the state file's {@code TaskEscalationMapper} writes too (design
 * D7 of fix-untruthful-operator-reports, as amended).
 *
 * <p>Implements FR11, M3 of add-manual-run; FR3 of type-untrusted-text; FR7 of
 * define-executor-contract; FR8 of fix-untruthful-operator-reports; FR7, FR14 of
 * add-signal-transitions.
 */
@UntrustedExit
final class EscalationMapper {

    private EscalationMapper() {}

    static EscalationDto toDto(EscalationReport report) {
        return switch (report) {
            case EscalationReport.AttemptsExhausted exhausted ->
                new EscalationDto.AttemptsExhausted(EscalationKind.word(report), null, null, exhausted.limit());
            case EscalationReport.DecisionNeeded decisionNeeded ->
                new EscalationDto.DecisionNeeded(
                        EscalationKind.word(report),
                        null,
                        null,
                        decisionNeeded.question().raw(),
                        LawOptionMapper.gnomeTexts(decisionNeeded.options()),
                        LawOptionMapper.toDtos(decisionNeeded.options()));
            case EscalationReport.CannotVerify cannotVerify ->
                new EscalationDto.CannotVerify(
                        EscalationKind.word(report),
                        null,
                        null,
                        cannotVerify.check().label().raw(),
                        cannotVerify.reason().raw(),
                        cannotVerify.details().raw());
            case EscalationReport.PipelineMismatch pipelineMismatch ->
                switch (pipelineMismatch.cause()) {
                    case MismatchCause.StaleStage stale ->
                        new EscalationDto.PipelineMismatch(
                                EscalationKind.word(report),
                                null,
                                null,
                                stale.stage().raw(),
                                null,
                                null);
                    case MismatchCause.ExecutorVersion changed ->
                        new EscalationDto.PipelineMismatch(
                                EscalationKind.word(report),
                                null,
                                null,
                                null,
                                new EscalationDto.ExecutorVersion(
                                        changed.executor().raw(),
                                        changed.recorded().raw(),
                                        changed.current().raw()),
                                null);
                    case MismatchCause.RuleGone(RuleRef rule) ->
                        new EscalationDto.PipelineMismatch(
                                EscalationKind.word(report), null, null, null, null, ruleOf(rule));
                };
            case EscalationReport.CannotExecute cannotExecute ->
                // The denials of a round that left no attempt record ride the escalation
                // itself (FR2 of fix-denial-attribution-durability), through the one
                // finding shape a check's findings and an attempt's denials already use.
                new EscalationDto.CannotExecute(
                        EscalationKind.word(report),
                        null,
                        null,
                        cannotExecute.cause().raw(),
                        AttemptMapper.toFindings(Denial.findings(cannotExecute.denials())));
            case EscalationReport.BudgetExhausted budgetExhausted ->
                new EscalationDto.BudgetExhausted(
                        EscalationKind.word(report),
                        null,
                        null,
                        budgetExhausted.bound().raw());
            case EscalationReport.TransitionStopped stopped ->
                new EscalationDto.TransitionStopped(
                        EscalationKind.word(report),
                        null,
                        null,
                        ruleOf(stopped.rule()),
                        stopped.reason().wire(),
                        stopped.limit(),
                        stopped.transitions().stream()
                                .map(EscalationMapper::transition)
                                .toList(),
                        // Through the one finding shape: the level and the fingerprint decided the
                        // stop, and neither tells the document's reader anything (FR14).
                        AttemptMapper.toFindings(stopped.findings().stream()
                                .map(VerdictAnswer.Result::finding)
                                .toList()));
        };
    }

    private static EscalationDto.Rule ruleOf(RuleRef rule) {
        return new EscalationDto.Rule(rule.stage(), rule.signal().name());
    }

    /**
     * One transition of a stopped report: the visit it opened, with the rule and the source its
     * entry reason names — present on every visit a signal opened, which each transition is.
     */
    private static EscalationDto.Transition transition(StageVisit opened) {
        EntryReason reason = Objects.requireNonNull(
                opened.reason(), "EscalationMapper: a stopped transition's visit carries no entry reason");
        RuleRef rule = reason.rule();
        return new EscalationDto.Transition(
                opened.number(),
                rule.stage(),
                rule.signal().name(),
                reason.source().wire());
    }
}
