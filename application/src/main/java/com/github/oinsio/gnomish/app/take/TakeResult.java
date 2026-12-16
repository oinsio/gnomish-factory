package com.github.oinsio.gnomish.app.take;

import com.github.oinsio.gnomish.app.port.run.ProviderHold;
import com.github.oinsio.gnomish.app.port.tracker.ParkReason;
import com.github.oinsio.gnomish.domain.engine.TaskState;
import com.github.oinsio.gnomish.untrustedtext.UntrustedText;
import org.jspecify.annotations.Nullable;

/**
 * The runner-level result of one {@code take} run (design D2): {@link Delivered} —
 * the engine reached {@code Completed} and the task was finished on the tracker;
 * {@link AwaitingHuman} — the engine's outcome maps to a {@code park} call, carrying
 * the {@link ParkReason} that decides how the task can be resumed (design D3);
 * {@link Aborted} — a durability guarantee broke or the run crashed (task 5.3, not
 * produced by {@link TakeOutcomeMapper}); {@link Revoked} — the claim was lost
 * mid-run (task 5.5); {@link EmptyQueue} — bare auto mode's queue had nothing
 * eligible at all, the clean cron no-op (design D16); {@link Skipped} — no engine
 * run happened for any other reason, e.g. every eligible candidate lost its claim
 * race (later tasks); {@link InfrastructureUnavailable} — a configured dependency the claim needs
 * before any engine run could start never answered, so the claim was released plain with no
 * penalty (FR9 of add-base-ref-resolution; produced by every claim-time fetch origin never
 * answered — a fresh claim's base resolution, a resume's pinned-ref refresh, and the task-branch
 * lookup (finding F6 of tighten-spec-contract) — and the type task 7.3's remote outage gate
 * consults to learn a slot hit an infrastructure failure); {@link OperatorPreconditionUnmet} — an
 * operator precondition refused the claimed run before any engine run (FR14 of
 * add-sandbox-base-image), so the claim was released plain, as for an outage; {@link ProviderHeld} — a
 * round, a check or a consult of the claimed run met a provider hold (FR14 of
 * add-subscription-limit-gate), so the claim was released plain and the round is started again at
 * the next pickup.
 *
 * <p>This is deliberately a runner-level type, not a {@code TaskOutcome} variant
 * (design D2): the engine knows nothing about trackers, claims, or revocation: those
 * are external events of the run, layered on top by {@code app.take}. Every variant
 * carries the final {@link TaskState} it was produced from (except {@link EmptyQueue},
 * {@link Skipped}, {@link InfrastructureUnavailable}, {@link OperatorPreconditionUnmet} and {@link
 * ProviderHeld}, which have none: no engine run happened, or the one that did recorded nothing) so a later reporting step (task 5.11) can render a summary from the result alone,
 * mirroring how {@code TaskOutcome} carries {@code finalState} for the same reason.
 *
 * <p>Inert value data compared by content.
 *
 * <p>Implements FR18, D2, D3 of add-tracker-port; FR14 of add-subscription-limit-gate.
 */
public sealed interface TakeResult
        permits TakeResult.Delivered,
                TakeResult.AwaitingHuman,
                TakeResult.Aborted,
                TakeResult.Revoked,
                TakeResult.EmptyQueue,
                TakeResult.Skipped,
                TakeResult.InfrastructureUnavailable,
                TakeResult.OperatorPreconditionUnmet,
                TakeResult.ProviderHeld {

    /**
     * The engine reached {@code Completed}: the task was (or is about to be)
     * finished on the tracker with {@code summary} as the final report text
     * (FR18).
     *
     * <p>Implements FR18, D3 of add-tracker-port.
     *
     * @param finalState the final task state the engine returned; never null
     * @param summary finished text of the final report posted to the tracker: a report builder's
     *     output, whose quoted captures already left their carriers through the comment exit's
     *     inline shape (design D6), so the writer publishes it as it stands; never blank
     */
    record Delivered(TaskState finalState, String summary) implements TakeResult {

        public Delivered {
            summary = requireNonBlankText(summary, "summary");
        }
    }

    /**
     * The task was (or is about to be) parked into {@code AwaitingHuman} with
     * {@code reason} and {@code report} (design D3): {@code CHECKPOINT} for a
     * {@code manual} pipeline pause, {@code ESCALATION} for an escalation kind
     * that needs a human decision ({@code AttemptsExhausted}, {@code
     * DecisionNeeded}), {@code INFRA} for an escalation kind that needs a fix
     * followed by a retry ({@code CannotVerify}, {@code CannotExecute}, {@code
     * PipelineMismatch}).
     *
     * <p>Implements FR18, D3 of add-tracker-port.
     *
     * @param finalState the final task state the engine returned, or the state the task branch
     *     records for a park outside the engine (a quarantine, a tripped abort fuse); null when no
     *     recorded state could be read (design D14 of fix-untruthful-operator-reports)
     * @param reason why the task was parked; never null
     * @param report finished text describing the situation and the return path;
     *     never blank
     */
    record AwaitingHuman(@Nullable TaskState finalState, ParkReason reason, String report) implements TakeResult {

        public AwaitingHuman {
            report = requireNonBlankText(report, "report");
        }
    }

    /**
     * A durability guarantee broke (engine {@code Aborted}) or the run itself
     * crashed with an uncaught exception (design D3). Not produced by {@link
     * TakeOutcomeMapper}; the abort path is task 5.3.
     *
     * <p>Implements D3 of add-tracker-port.
     *
     * @param finalState the last known task state: the engine's, or the state the task branch
     *     records for a crash outside the engine; null when no recorded state could be read
     *     (design D14 of fix-untruthful-operator-reports)
     * @param cause description of what went wrong, carried; never blank
     */
    record Aborted(@Nullable TaskState finalState, UntrustedText cause) implements TakeResult {

        public Aborted {
            cause = requireNonBlank(cause, "cause");
        }
    }

    /**
     * The claim was lost mid-run: another instance (or a human) took the task
     * over while this instance was still executing (design D2). Not produced by
     * {@link TakeOutcomeMapper}; revocation handling is task 5.5.
     *
     * <p>Implements D2 of add-tracker-port.
     *
     * @param finalState the last known task state at the point of revocation;
     *     never null
     * @param note salvage note left for the new claim holder, carried: it quotes the revocation
     *     reason the tracker reported; never blank
     */
    record Revoked(TaskState finalState, UntrustedText note) implements TakeResult {

        public Revoked {
            note = requireNonBlank(note, "note");
        }
    }

    /**
     * Bare auto mode's {@code listReady} queue (after the abort-backoff
     * filter) had nothing eligible at all: a structurally empty queue, the
     * normal steady state of a cron factory (design D16, "a bare-take empty
     * queue is a clean no-op", proposal U4). Distinct from {@link Skipped}:
     * nothing existed to compete for, so there is nothing to name as a
     * refusal — carries no fields, since there is nothing to summarize.
     *
     * <p>Kept as its own variant rather than a {@link Skipped} message,
     * because exit-code mapping (design D16) needs to tell this case apart
     * from a genuine refusal at the type level, not by matching free text
     * (task 5.12): an empty queue exits 0, while every other {@link Skipped}
     * case — including "every eligible candidate lost the claim race" —
     * exits 15. That race-loss case is deliberately NOT {@link EmptyQueue}:
     * the queue was not empty, one or more real candidates existed and this
     * instance failed to secure any of them this round, which is
     * refusal-shaped ("nothing to take this run") rather than the queue
     * genuinely having nothing in it.
     *
     * <p>Implements D16 of add-tracker-port.
     */
    record EmptyQueue() implements TakeResult {}

    /**
     * No engine run happened at all: the run was skipped before {@code
     * engine.run} was ever called, e.g. every eligible candidate lost its
     * claim race on bare auto mode (later tasks). Carries no {@link
     * TaskState} — there is none to carry. Reserved for genuine refusals: an
     * empty queue is {@link EmptyQueue} instead (see its javadoc for the
     * reasoning behind the split).
     *
     * @param reason description of why the run was skipped, carried: a refusal usually quotes
     *     what a tracker or a subprocess said; never blank
     */
    record Skipped(UntrustedText reason) implements TakeResult {

        public Skipped {
            reason = requireNonBlank(reason, "reason");
        }
    }

    /**
     * A configured dependency the claim needed before any engine run could start never answered —
     * the daemon's infrastructure condition, not the task's — so the claim was released plain, back
     * to {@code Ready}, with no abort marker and no comment: distinct from {@link Skipped}, which
     * covers a genuine refusal of the task itself (design D9, FR9 of add-base-ref-resolution).
     * Carries no {@link TaskState}: no engine run happened, the same boundary {@link Skipped} draws.
     *
     * <p>Named for task 7.3's remote outage gate to consult: a slot ending here is exactly "this
     * slot's infrastructure failure" the gate opens on — whether the unreachable refresh was a
     * fresh claim's base resolution or a resume's pinned-ref refresh (design D13).
     *
     * @param reason description of what did not answer, carried: it embeds the failing remote
     *     command's own words; never blank
     */
    record InfrastructureUnavailable(UntrustedText reason) implements TakeResult {

        public InfrastructureUnavailable {
            reason = requireNonBlank(reason, "reason");
        }
    }

    /**
     * An operator precondition refused the claimed run before any engine run — the factory clone's
     * ref format, the container runtime, the sandbox image's contract or its git floor — so the
     * claim was released plain, with no abort marker, backoff or fuse charge (design D18 of
     * add-sandbox-base-image). Distinct from {@link InfrastructureUnavailable}: a dead remote
     * recovers by itself, a precondition does not, so a retry without the operator's fix meets the
     * same refusal. Under {@code serve} the slot reports it, and {@code kind}'s condition holds the
     * feed off the tracker until its probe passes (design D19). Carries no {@link TaskState}: no
     * engine run happened.
     *
     * <p>Implements FR14 of add-sandbox-base-image.
     *
     * @param reason the refusal and its fix, carried: the check's message quotes what git or the
     *     runtime printed; never blank
     * @param kind which precondition refused; never null
     */
    record OperatorPreconditionUnmet(UntrustedText reason, DaemonConditionKind kind) implements TakeResult {

        public OperatorPreconditionUnmet {
            reason = requireNonBlank(reason, "reason");
        }
    }

    /**
     * A round, a check or a consult of the claimed run met a provider hold — the executor answered
     * {@code failed/infrastructure} with the reason {@code quota} or {@code credit} — so the claim
     * was released plain, with no abort marker, backoff or fuse charge and no park (design D4 of
     * add-subscription-limit-gate). Distinct from {@link OperatorPreconditionUnmet}: the hold is an
     * account's, it usually ends by itself, and no probe closes it. Carries no {@link TaskState}:
     * the round that met the hold was not recorded, so the next pickup starts it again under the
     * same attempt number.
     *
     * <p>Implements FR14 of add-subscription-limit-gate.
     *
     * @param reason the release and the hold, carried: the factory's sentence around the refusal's
     *     own line; never blank
     * @param condition the hold's facts — the executor, the reason, the reset instant and the
     *     models it covers — which the condition is recorded from; never null
     */
    record ProviderHeld(UntrustedText reason, ProviderHold condition) implements TakeResult {

        public ProviderHeld {
            reason = requireNonBlank(reason, "reason");
        }
    }

    /**
     * Fails fast on a blank {@link AwaitingHuman#report} or {@link Delivered#summary}: every
     * {@link TakeResult} variant's free-text field must describe what happened, since a caller
     * renders a report from it alone (FR18). Kept as a shared static method rather than inline in
     * the compact constructor: PIT's record filter suppresses all mutations inside a record's
     * canonical constructor, which would silently exempt this validation from the 100% mutation
     * gate.
     */
    private static String requireNonBlankText(String value, String component) {
        if (value.isBlank()) {
            throw new IllegalArgumentException("TakeResult." + component + " must not be blank");
        }
        return value;
    }

    /**
     * The carrier twin of the validator above, for the six variants whose free text embeds
     * captured text and therefore travels as {@code UntrustedText} (design D4 of
     * type-untrusted-text). {@link AwaitingHuman#report} and {@link Delivered#summary} deliberately
     * keep the {@code String} form: each is a report builder's finished output, already rendered
     * once through the comment exit for its two readers (design D6), so a carrier there would ask
     * a second rendering of every writer that publishes one.
     */
    private static UntrustedText requireNonBlank(UntrustedText value, String component) {
        if (value.isBlank()) {
            throw new IllegalArgumentException("TakeResult." + component + " must not be blank");
        }
        return value;
    }
}
