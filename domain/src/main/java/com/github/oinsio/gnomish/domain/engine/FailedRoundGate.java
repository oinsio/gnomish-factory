package com.github.oinsio.gnomish.domain.engine;

import com.github.oinsio.gnomish.domain.engine.port.DiskHeadroom;
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskProbe;
import com.github.oinsio.gnomish.domain.engine.port.RuntimeDiskRefusedException;

/**
 * The failed-round gate of the attempt loop (design D17 as amended 2026-12-04 of
 * harden-verification-integrity): a round that ended with a failed result is no verdict while the
 * container runtime's free space is under its thresholds. The {@link StageAttemptLoop} asks it once
 * per round, after the round ran and before the round becomes a record — before either commit and
 * before the unrecorded arm escalates.
 *
 * <p>A round's result is failed when the executor's result failed in any class — {@code quality}
 * (a {@link Verdict.Fail} with no chain run), {@code limit} (a {@link Stop.BudgetExhausted}),
 * {@code infrastructure} reported or thrown (an {@link RoundOutcome.Unrecorded} whose accounting
 * says so) — or when any check result of the round is not a pass, an advisory one under an overall
 * pass included. A pass, a question and a {@code pending} no one can poll are not asked about.
 *
 * <p>Under the thresholds the gate throws {@link RuntimeDiskRefusedException} with the reading it
 * took: nothing is recorded, no attempt is burned and the run ends as an unmet operator
 * precondition, leaving the shape a kill before the round's state commit leaves. It only reads: the
 * reading right after the failure is the evidence, and the leftovers go at the next box creation or
 * by the sweep. A probe that cannot be read leaves the round as it is, with one WARN line naming the
 * round, written by {@link RoundFailures} (the round's port-failure lines; ADR 0004, deviation 1). One
 * instance per run, holding only the run's probe (NFR-R1 of add-stage-engine).
 *
 * <p>Implements FR15 of harden-verification-integrity.
 */
final class FailedRoundGate {

    private final RuntimeDiskProbe probe;

    /** @param probe the run's free-space probe of its container runtime; never null */
    FailedRoundGate(RuntimeDiskProbe probe) {
        this.probe = probe;
    }

    /**
     * Lets {@code outcome} be recorded, or refuses it when it carries a failed result and the
     * runtime's free space is under the thresholds.
     *
     * @param outcome the round as it ended, not yet recorded; never null
     * @throws RuntimeDiskRefusedException when the round failed while the free space was too little
     */
    void admit(RoundOutcome outcome) {
        if (!failed(outcome)) {
            return;
        }
        DiskHeadroom reading;
        try {
            reading = probe.read();
        } catch (RuntimeException unread) {
            RoundFailures.diskProbeUnread(outcome.key(), unread);
            return;
        }
        reading.require();
    }

    /** Whether the round ended with a failed result of its executor or of any of its checks. */
    static boolean failed(RoundOutcome outcome) {
        return switch (outcome) {
            case RoundOutcome.Judged judged ->
                !(judged.verdict() instanceof Verdict.Pass)
                        || judged.record().checkResults().stream()
                                .anyMatch(check -> !(check.verdict() instanceof Verdict.Pass));
            case RoundOutcome.Stopped stopped -> stopped.record().stop() instanceof Stop.BudgetExhausted;
            case RoundOutcome.Unrecorded unrecorded -> unrecorded.escalation().failed();
        };
    }
}
