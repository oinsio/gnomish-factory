package com.github.oinsio.gnomish.app.sandboxlifecycle;

import com.github.oinsio.gnomish.domain.branch.ClaimEpoch;
import java.time.Duration;
import org.jspecify.annotations.Nullable;

/**
 * What the sweep read from one listed {@code tracked} object for its ownership verdict: the labels
 * fixed at its creation and the age the runtime reports (design D14, D15 of
 * harden-verification-integrity). Never a name: rows 2 and 8 of ADR 0021's table compare the task
 * and the epoch, so the unnamed seed helper needs no case of its own.
 *
 * @param taskKey the object's base task key: its task label with a judge or verification box's
 *     role suffix removed; never blank
 * @param probe whether its role label names the probe (row 4)
 * @param instance the instance label's value, or null when the object carries none
 * @param epoch the epoch label's claim epoch, or null when the object carries none readable
 * @param age the object's age at this pass, as the runtime reports it; never null
 */
public record StampedObject(
        String taskKey,
        boolean probe,
        @Nullable String instance,
        @Nullable ClaimEpoch epoch,
        Duration age) {}
