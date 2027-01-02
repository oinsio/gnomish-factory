package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.pipeline.Severity;
import com.github.oinsio.gnomish.domain.pipeline.Signal;
import com.github.oinsio.gnomish.domain.pipeline.StageDefinition;
import com.github.oinsio.gnomish.domain.pipeline.Threshold;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Shapes a round that records itself into the {@link RoundOutcome} the {@link StageAttemptLoop}
 * routes: a completed round with the results of its verify chain ({@link #verified}), and the two
 * that needed no chain, a {@link AttemptAccounting.BurnAttempt} and a {@link
 * AttemptAccounting.EndStage} the {@link ExecutorOutcomeClassifier} gave. It derives a chain's overall
 * verdict (design D4 of add-stage-engine) and its record classification (FR13), and collects the
 * prior attempts' failures fed forward (FR4 of add-stage-engine). Pure functions over values: it
 * holds no collaborator and no state.
 *
 * <p>An executor-reported {@code failed/quality} round (FR7 of define-executor-contract) is
 * recorded as a {@link AttemptRecord.Result#QUALITY_FAILURE} whose one check result carries the
 * executor's findings as a {@link Verdict.Fail} under the label {@code executor:<stage>}. That
 * one result is what makes the findings join {@link #priorFailures} — the same feedback path a
 * failed check takes — and what the round's commit persists, so a later attempt and a resumed run
 * read the same feedback. No check ran: the verify chain is never invoked for such a round. The
 * label's index is {@code 0}, the placeholder {@code state.json} reads every index back as, since
 * the result has no position in the stage's verify list.
 *
 * <p>Implements FR4, FR6, FR13 of add-stage-engine; FR5 of make-checkpoint-gate-durable; FR7 of
 * define-executor-contract; FR5 of add-signal-transitions.
 */
final class RoundRecords {

    /** The label prefix of the check result an executor-reported quality failure records. */
    static final String EXECUTOR_LABEL_PREFIX = "executor:";

    private RoundRecords() {}

    /**
     * Records a {@code failed/quality} round WITHOUT verifying (FR7 of define-executor-contract):
     * its usage and denials, one check result carrying the executor's findings, the {@link
     * AttemptRecord.Result#QUALITY_FAILURE} classification and no stop. The outcome's verdict is
     * that result's {@link Verdict.Fail}, so the loop burns an attempt as for a failed check.
     */
    static RoundOutcome.Judged qualityFailed(
            RecordedRound round, StageDefinition stage, ExecutionResult result, AttemptAccounting.BurnAttempt burn) {
        var verdict = VerdictDerivation.derive(new VerdictAnswer.QualityFailure(burn.findings()), Threshold.DEFAULT);
        var ref = new CheckRef(0, UntrustedText.manifest(EXECUTOR_LABEL_PREFIX + stage.name()));
        var record = round.record(
                AttemptRecord.Result.QUALITY_FAILURE,
                List.of(new CheckResult(ref, verdict, Duration.ZERO, Severity.BLOCKING, List.of())),
                List.of(),
                result.denials(),
                Stop.none(),
                Optional.empty());
        return new RoundOutcome.Judged(round.key(), record, verdict, result.trace(), Optional.empty());
    }

    /**
     * Records a round whose accounting ends the stage WITHOUT verifying ({@link
     * AttemptAccounting.EndStage}): its usage and denials, no check results, the accounting's
     * classification and its stop — the question and options of a decision request verbatim (FR6;
     * FR5 of make-checkpoint-gate-durable), or the bound a {@code failed/limit} round reached (FR7
     * of define-executor-contract), so the round's commit carries the verdict with its usage.
     */
    static RoundOutcome.Stopped stopped(RecordedRound round, ExecutionResult result, AttemptAccounting.EndStage end) {
        var record = round.record(end.result(), List.of(), List.of(), result.denials(), end.stop(), Optional.empty());
        return new RoundOutcome.Stopped(round.key(), record, result.trace());
    }

    /**
     * Records a {@code completed} round after its verify chain ran: its overall {@link Verdict} (design
     * D4), derived once for the record's {@link AttemptRecord.Result} (FR13, design D5) and the
     * outcome alike, the chain's results and votes, and, for a {@link Verdict.CannotVerify}, the stop
     * naming the check that broke the chain, its last result (FR5 of make-checkpoint-gate-durable).
     * The record carries the round's signal only beside a pass: the signal of a round that failed
     * verification, or reached no verdict, is ignored (FR5 of add-signal-transitions).
     */
    static RoundOutcome.Judged verified(
            RecordedRound round,
            ExecutionResult completed,
            VerificationResult verification,
            Optional<RoundSignal> given) {
        var verdict = overallVerdict(verification);
        var stop = verdict instanceof Verdict.CannotVerify cv
                ? new Stop.CannotVerify(verification.results().getLast().checkRef(), cv.reason(), cv.details())
                : Stop.none();
        Optional<Signal> counted = verdict instanceof Verdict.Pass ? given.map(RoundSignal::signal) : Optional.empty();
        var record = round.record(
                resultOf(verdict), verification.results(), verification.votes(), completed.denials(), stop, counted);
        return new RoundOutcome.Judged(round.key(), record, verdict, completed.trace(), given);
    }

    /**
     * Maps a round's overall {@link Verdict} to its {@link AttemptRecord.Result} (FR13): {@link
     * Verdict.Pass} → {@code PASSED}, {@link Verdict.Fail} → {@code QUALITY_FAILURE}, {@link
     * Verdict.CannotVerify} → {@code CANNOT_VERIFY}. Exhaustive switch, no {@code default}.
     */
    private static AttemptRecord.Result resultOf(Verdict verdict) {
        return switch (verdict) {
            case Verdict.Pass ignored -> AttemptRecord.Result.PASSED;
            case Verdict.Fail ignored -> AttemptRecord.Result.QUALITY_FAILURE;
            case Verdict.CannotVerify ignored -> AttemptRecord.Result.CANNOT_VERIFY;
        };
    }

    /**
     * Collects every result of all prior recorded rounds that {@link CheckResult#failsStage() failed
     * the stage}, in round order, into the feedback the next executor request carries (FR4) — an
     * executor-reported quality failure's findings included, since its record carries them as a
     * check result; an advisory note is passed for control flow and stays out (FR6 of
     * harden-verification-integrity). Empty on the first round.
     */
    static List<CheckResult> priorFailures(TaskState state) {
        var failures = new ArrayList<CheckResult>();
        for (var attempt : state.attempts()) {
            for (var result : attempt.checkResults()) {
                if (result.failsStage()) {
                    failures.add(result);
                }
            }
        }
        return failures;
    }

    /**
     * Derives the round's overall verdict from the verify chain (design D4): the {@link
     * Verdict.Fail}/{@link Verdict.CannotVerify} of the blocking check that broke it — the chain's
     * last result, since only a result that {@link CheckResult#failsStage() fails the stage} breaks
     * it — and otherwise a pass with nothing to report, an empty chain's and one whose every
     * non-pass was advisory alike (FR6 of harden-verification-integrity).
     */
    static Verdict overallVerdict(VerificationResult verification) {
        var results = verification.results();
        if (!results.isEmpty() && results.getLast().failsStage()) {
            return results.getLast().verdict();
        }
        return VerdictDerivation.derive(new VerdictAnswer.Sarif(List.of(), null), Threshold.DEFAULT);
    }
}
