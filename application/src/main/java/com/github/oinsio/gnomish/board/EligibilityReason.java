package com.github.oinsio.gnomish.board;

import com.github.oinsio.gnomish.app.port.tracker.ConditionIdentity;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Why a Ready row would not be claimed by the feed right now, mirroring
 * {@code FeedPolicy.selectClaimCandidates}'s actual skip-reason precedence
 * (design D7): {@link InBackoff} (checked first via {@code BackoffPolicy}),
 * then {@link Finished} (terminal, defensively dropped by the feed), then
 * {@link Held} (a provider condition in force for this factory holds the
 * task), then {@link WipHeld} (a fresh task skipped while the open-front count is at or
 * above the WIP limit — returned tasks never carry this reason). A {@code
 * null} {@link ReadyRow#eligibilityReason()} means none of these apply: the
 * row is eligible now.
 *
 * <p>Inert value data compared by content.
 *
 * <p>Implements FR2 of add-board-command; FR9 of add-subscription-limit-gate
 * ({@link Held}).
 */
public sealed interface EligibilityReason
        permits EligibilityReason.InBackoff,
                EligibilityReason.Finished,
                EligibilityReason.Held,
                EligibilityReason.WipHeld {

    /**
     * The task is currently backed off per {@code BackoffPolicy.isBackedOff},
     * with {@code deadline} the materialized instant the backoff window
     * expires ({@code lastAbortAt + delay(count, base, cap)}, design D3).
     *
     * @param deadline the instant backoff expires; never null
     */
    record InBackoff(Instant deadline) implements EligibilityReason {
        public InBackoff {
            Objects.requireNonNull(deadline, "deadline");
        }
    }

    /**
     * The task's recorded history contains a finish report, making it
     * terminal (reopened or not); the feed defensively drops it regardless
     * of backoff or WIP state.
     */
    record Finished() implements EligibilityReason {}

    /**
     * The task's held fact names a provider condition that is open and in
     * force for this factory (design D7, D20 of add-subscription-limit-gate):
     * the feed skips it until that condition ends.
     *
     * @param condition the identity of the condition that holds the task —
     *     its executor, account and model scope; never null
     * @param resetsAt the instant the condition's time comes, or {@code null}
     *     when it holds until a human closes it (no reset instant, or a
     *     called human)
     */
    record Held(ConditionIdentity condition, @Nullable Instant resetsAt) implements EligibilityReason {
        public Held {
            Objects.requireNonNull(condition, "condition");
        }
    }

    /**
     * A fresh (non-returned) task the feed skips because the open-front
     * count is at or above the configured WIP limit. Returned tasks bypass
     * the WIP gate entirely and never carry this reason.
     */
    record WipHeld() implements EligibilityReason {}
}
